package org.jetbrains.bazel.clion.ui.notifications

import com.intellij.concurrency.ConcurrentCollectionFactory
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Document
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.toNioPathOrNull
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.ui.EditorNotifications
import com.jetbrains.cidr.lang.CLanguageKind
import com.jetbrains.cidr.lang.OCFileTypeHelpers
import com.jetbrains.cidr.lang.OCLanguageKind
import com.jetbrains.cidr.lang.preprocessor.OCUnresolvedIncludes
import com.jetbrains.cidr.lang.workspace.OCResolveConfiguration
import com.jetbrains.cidr.lang.workspace.OCResolveConfigurations
import com.jetbrains.cidr.lang.workspace.compiler.OCCompilerKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.clion.sync.CcBuildTarget
import org.jetbrains.bazel.clion.workspace.CcResolveConfiguration
import org.jetbrains.bazel.clion.workspace.CcTargetUtils
import org.jetbrains.bazel.clion.workspace.getCcIdentifier
import org.jetbrains.bazel.commons.getLocalRepositories
import org.jetbrains.bazel.sync.workspace.DefaultOutputLocationResolver
import org.jetbrains.bazel.sync.workspace.snapshot.findBuildData
import org.jetbrains.bazel.sync.workspace.snapshot.workspaceSnapshotOrNull
import org.jetbrains.bazel.ui.notifications.UnresolvedImportChecker
import org.jetbrains.bsp.protocol.BuildTarget
import org.jetbrains.bsp.protocol.OutputLocation
import org.jetbrains.bsp.protocol.OutputLocationCollection
import org.jetbrains.bsp.protocol.generatedSources
import org.jetbrains.bsp.protocol.isGenerated
import org.jetbrains.bsp.protocol.relativeNioPath
import java.util.Collections
import kotlin.io.path.exists

@ApiStatus.Internal
class CcUnresolvedImportChecker : UnresolvedImportChecker() {
  override fun isApplicable(project: Project, file: VirtualFile): Boolean =
    OCResolveConfigurations.getAllBuildConfigurationsOfTargetsOfFile(file, project).any { it.getCcIdentifier() != null }

  override fun hasUnresolvedImport(project: Project, psiFile: PsiFile): Boolean {
    val file = psiFile.virtualFile ?: return false
    val configurations = OCResolveConfigurations.getAllBuildConfigurationsOfTargetsOfFile(file, project)
      .filter { it.getCcIdentifier() != null }
    if (configurations.isEmpty()) return false

    val document = PsiDocumentManager.getInstance(project).getDocument(psiFile) ?: return false
    project.service<CcIncludeNotificationUpdates>().watch(file, document)
    val hasUnresolvedInclude =
      !OCUnresolvedIncludes.of(document).value.isNullOrEmpty() || hasUnresolvedImplicitInclude(project, file, configurations)
    return hasUnresolvedInclude && fileHasMissingGeneratedCode(project, file)
  }

  private fun hasUnresolvedImplicitInclude(
    project: Project,
    file: VirtualFile,
    configurations: List<OCResolveConfiguration>,
  ): Boolean {
    val path = file.toNioPathOrNull() ?: return false
    val snapshot = project.workspaceSnapshotOrNull ?: return false
    val compilerConfigurations = configurations.mapNotNull { configuration ->
      val identifier = configuration.getCcIdentifier() ?: return@mapNotNull null
      val language = configuration.getDeclaredLanguageKind(file) ?: return@mapNotNull null
      val kind = configuration.getCompilerSettings(language, file).compilerKind ?: return@mapNotNull null
      CompilerConfiguration(identifier, language, kind)
    }
    if (compilerConfigurations.isEmpty()) return false

    val resolver = DefaultOutputLocationResolver.createExecrootResolving(snapshot.bazelInfo)
    val repositories = snapshot.repoMapping.getLocalRepositories()
    return snapshot.fileToTarget.getTargetsByFile(path).asSequence()
      .mapNotNull { snapshot.targets.findTargetByKey(it) }
      .any { target ->
        ProgressManager.checkCanceled()
        val compilerInfo = CcTargetUtils.findCompiler(project, snapshot, target)
        val identifier = compilerInfo
          ?.let { CcTargetUtils.toResolveEquivalenceClass(target, it) }
          ?.let { CcResolveConfiguration.Identifier(it.hashCode(), it.configuration) }
        val configuration = compilerConfigurations.singleOrNull { it.identifier == identifier }
          ?: compilerConfigurations.singleOrNull { it.identifier.configurationId == target.key.configuration }
          ?: compilerConfigurations.singleOrNull { it.language == target.headerLanguageKind() }
          ?: return@any false
        val toolchainOptions = when (configuration.language) {
          CLanguageKind.C -> compilerInfo?.cSwitches.orEmpty()
          CLanguageKind.CPP -> compilerInfo?.cppSwitches.orEmpty()
          else -> return@any false
        }
        CcTargetUtils.resolveImplicitIncludes(
          target,
          configuration.kind,
          configuration.language,
          compilerInfo?.builtinIncludes ?: OutputLocationCollection.EMPTY,
          toolchainOptions,
        ) { resolver.resolve(it, repositories) }.any { !it.exists() }
      }
  }

  private data class CompilerConfiguration(
    val identifier: CcResolveConfiguration.Identifier,
    val language: OCLanguageKind,
    val kind: OCCompilerKind,
  )

  private fun BuildTarget.headerLanguageKind(): OCLanguageKind {
    val sourceLanguages = sources.getOutputLocations()
      .map { it.relativeNioPath.fileName.toString() }
      .filter { OCFileTypeHelpers.isSourceFile(it) }
      .mapNotNull { OCFileTypeHelpers.getLanguageKind(it) }
      .distinct()
      .toList()
    return sourceLanguages.singleOrNull() ?: CLanguageKind.CPP
  }

  override fun generatedOutputs(target: BuildTarget): Sequence<OutputLocation> {
    val sources = target.generatedSources().filter {
      val name = it.relativeNioPath.fileName.toString()
      OCFileTypeHelpers.isSourceFile(name) || OCFileTypeHelpers.isHeaderFile(name)
    }
    val cc = target.findBuildData<CcBuildTarget>() ?: return sources
    val headers = sequenceOf(cc.ruleContext?.headers, cc.ruleContext?.textualHeaders, cc.compilationContext.headers)
      .filterNotNull()
      .flatMap { it.getOutputLocations() }
      .filter { it.isGenerated }
    return (sources + headers).distinct()
  }
}

@Service(Service.Level.PROJECT)
@ApiStatus.Internal
class CcIncludeNotificationUpdates(private val project: Project, private val coroutineScope: CoroutineScope) {
  private val watched = weakDocumentSet()

  // extracted to a function for clarity; weak set will not keep disposed entries
  private fun weakDocumentSet(): MutableSet<Document> =
    Collections.newSetFromMap(ConcurrentCollectionFactory.createConcurrentWeakMap<Document, Boolean>())

  fun watch(file: VirtualFile, document: Document) {
    if (!watched.add(document)) return
    val unresolvedIncludes = OCUnresolvedIncludes.of(document)
    coroutineScope.launch {
      unresolvedIncludes.collect { EditorNotifications.getInstance(project).updateNotifications(file) }
    }
  }
}
