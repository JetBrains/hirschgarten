package org.jetbrains.bazel.clion.workspace

import com.intellij.openapi.application.readAction
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.util.concurrency.annotations.RequiresReadLock
import com.jetbrains.cidr.lang.CLanguageKind
import com.jetbrains.cidr.lang.OCFileTypeHelpers
import com.jetbrains.cidr.lang.OCLanguageKind
import com.jetbrains.cidr.lang.workspace.OCCompilerSettings
import com.jetbrains.cidr.lang.workspace.OCResolveConfiguration
import com.jetbrains.cidr.lang.workspace.OCWorkspace
import org.jetbrains.bazel.clion.BazelCLionFeatureFlags
import org.jetbrains.bazel.clion.sync.CC_LANGUAGE_CLASS
import org.jetbrains.bazel.clion.sync.CcBuildTarget
import org.jetbrains.bazel.commons.LanguageClassService
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.sync.workspace.importer.BazelWorkspaceUpdater
import org.jetbrains.bazel.sync.workspace.importer.BazelWorkspaceUpdaterFactory
import org.jetbrains.bazel.sync.workspace.importer.WorkspaceUpdaterContext
import org.jetbrains.bazel.target.getBuildTargets
import org.jetbrains.bazel.target.targetStorage
import org.jetbrains.bsp.protocol.BuildTarget
import org.jetbrains.bsp.protocol.extractData
import java.nio.file.Path

private val LOG = logger<CcWorkspaceUpdater>()

/**
 * Adds a C/C++ file to the resolve configuration of its target in the [OCWorkspace], and removes a deleted file from it.
 *
 * A new file takes the compiler settings of a known file of the same configuration and language, so no compiler runs.
 * When the target has no file of that language, the file takes the settings of its language in the configuration.
 * These settings have no copts of the target. The next sync gives them.
 * The updater adds no content root to the `.cc-workspace` module.
 * The [OCWorkspace] stores its sources in the workspace model, and the file index takes them from there.
 *
 * The [OCWorkspace] follows a moved or a renamed file, so the configurations have the new path of the file.
 * [removeFileFromTarget] removes the new path when the file leaves the target.
 * [addFileToTarget] adds the file again when its language changes.
 */
internal class CcWorkspaceUpdater(private val project: Project) : BazelWorkspaceUpdater {

  class Factory : BazelWorkspaceUpdaterFactory {
    override fun createWorkspaceUpdater(context: WorkspaceUpdaterContext): BazelWorkspaceUpdater {
      if (!BazelCLionFeatureFlags.isCLionEnabled) {
        return BazelWorkspaceUpdater.EMPTY
      }

      return CcWorkspaceUpdater(context.project)
    }
  }

  private val workspace = OCWorkspace.getInstance(project)

  /** The configuration that the last sync gave each target. */
  private val configurationByTarget by lazy {
    CcResolveConfigurationTargetsService.getInstance(project).mapping()?.configurationByTarget.orEmpty()
  }

  private val removals = HashSet<SourceKey>()

  private val additions = HashMap<SourceKey, Addition>()

  override suspend fun removeFileFromTarget(label: Label, path: Path, newPath: Path?): Boolean {
    if (!isCcFile(path)) return false

    val urls = listOfNotNull(path, newPath).map { VfsUtilCore.pathToUrl(it.toString()) }
    val keys = readAction {
      if (!project.isCcTarget(label)) return@readAction emptyList()
      urls.flatMap { url -> workspace.getConfigurationsForFile(url).ccConfigurationIds().map { SourceKey(it, url) } }
    }
    if (keys.isEmpty()) return false

    removals.addAll(keys)
    return true
  }

  override suspend fun addFileToTarget(label: Label, path: Path): Boolean {
    if (!isCcFile(path)) return false

    val found = readAction { findAdditions(label, path) }
    var isQueued = false
    for (addition in found) {
      val key = SourceKey(addition.configurationId, addition.file.url)
      // the file stays in the configuration of a new target, also when a removal of the batch took it out
      removals.remove(key)
      if (addition.isPresent) continue

      if (additions.putIfAbsent(key, addition) == null) {
        isQueued = true
      }
    }
    return isQueued
  }

  override suspend fun commit() {
    if (removals.isEmpty() && additions.isEmpty()) return

    val model = workspace.getModifiableModel(CC_CLIENT_KEY, /* clear = */ false)
    try {
      for (removal in removals) {
        model.getConfigurationById(removal.configurationId)?.removeSource(removal.url)
      }

      for (addition in additions.values) {
        val configuration = model.getConfigurationById(addition.configurationId)
        if (configuration == null) {
          LOG.warn("Configuration ${addition.configurationId} is absent, ${addition.file} stays without compiler settings")
          continue
        }

        configuration.addSource(addition.file, addition.languageKind).copyFrom(addition.settings)
      }

      model.preCommit()
      model.commitAndContribute()
    }
    finally {
      Disposer.dispose(model)
      removals.clear()
      additions.clear()
    }
  }

  /** Returns one addition for each configuration of [label]. A label has more configurations, for example in a transition. */
  @RequiresReadLock
  private fun findAdditions(label: Label, path: Path): List<Addition> {
    val file = VirtualFileManager.getInstance().findFileByNioPath(path) ?: return emptyList()
    val isHeader = OCFileTypeHelpers.isHeaderFile(file.name)
    val sourceLanguageKind = if (isHeader) null else (OCFileTypeHelpers.getLanguageKind(file.name) ?: CLanguageKind.CPP)

    return project.targetStorage.getBuildTargets(label)
      .mapNotNull { target ->
        val configuration = findConfiguration(target) ?: return@mapNotNull null
        createAddition(configuration, file, sourceLanguageKind)
      }
      .distinctBy { it.configurationId }
  }

  /** Returns the configuration that the last sync gave [target]. The files of [target] do not matter. */
  @RequiresReadLock
  private fun findConfiguration(target: BuildTarget): OCResolveConfiguration? =
    configurationByTarget[target.key]?.let { workspace.getConfigurationById(it) }
}

private data class SourceKey(val configurationId: String, val url: String)

/**
 * [isPresent] is true when [file] is already a source of the configuration of [configurationId] with [languageKind].
 * A pointer of the [OCWorkspace] follows a renamed or a moved file, so the new path of the file can be present already.
 * A second event for the same file also finds it present. A present file needs no commit.
 */
private class Addition(
  val file: VirtualFile,
  val configurationId: String,
  val languageKind: OCLanguageKind,
  val settings: OCCompilerSettings,
  val isPresent: Boolean,
)

private fun isCcFile(path: Path): Boolean = LanguageClassService.getInstance().fromPath(path) == CC_LANGUAGE_CLASS

@RequiresReadLock
private fun Project.isCcTarget(label: Label): Boolean = targetStorage.getBuildTargets(label).any { it.extractData<CcBuildTarget>() != null }

/** Returns the ids of the configurations that the Bazel sync made. */
private fun List<OCResolveConfiguration>.ccConfigurationIds(): Set<String> =
  filter { it.getCcIdentifier() != null }.mapTo(HashSet()) { it.uniqueId }

/**
 * Creates the addition of [file] to [configuration]. [sourceLanguageKind] is `null` for a header.
 *
 * Every file of one language has the same settings in a configuration, so any file of the language gives them.
 * When the configuration has no file of the language, the file takes the settings of the language.
 */
private fun createAddition(
  configuration: OCResolveConfiguration,
  file: VirtualFile,
  sourceLanguageKind: OCLanguageKind?,
): Addition {
  val otherUrls = configuration.sourceUrls.asSequence().filter { it != file.url }
  val kind = sourceLanguageKind ?: headerLanguageKind(configuration, otherUrls)
  // a renamed file is already in the configuration, but its language can change
  val isPresent = configuration.getDeclaredLanguageKind(file) == kind

  val knownUrl = otherUrls.firstOrNull { configuration.getDeclaredLanguageKind(it) == kind }
  val settings = knownUrl?.let { configuration.getCompilerSettings(kind, it) } ?: configuration.getCompilerSettings(kind)
  return Addition(file, configuration.uniqueId, kind, settings, isPresent)
}

/**
 * A header has no language of its own, so it takes the one language of the files of its configuration, as in the sync.
 * The sync gives the headers that language too, else C++.
 */
private fun headerLanguageKind(configuration: OCResolveConfiguration, urls: Sequence<String>): OCLanguageKind =
  urls.mapNotNull { configuration.getDeclaredLanguageKind(it) }
    .distinct()
    .take(2)
    .singleOrNull() ?: CLanguageKind.CPP

private fun OCCompilerSettings.ModifiableModel.copyFrom(settings: OCCompilerSettings) {
  setCompiler(settings.compilerKind, settings.compilerExecutable, settings.compilerWorkingDir)
  setCompilerSwitches(settings.compilerSwitches)
  setPreprocessorDefines(settings.preprocessorDefines)
  setCompilerFeatures(settings.compilerFeatures)
  setHeadersSearchPaths(settings.headersSearchPaths)
  setEmbedSearchPaths(settings.embedSearchPaths)
  setModuleSearchPaths(settings.moduleSearchPaths)
  setImplicitIncludeUrls(settings.implicitIncludeUrls)
}
