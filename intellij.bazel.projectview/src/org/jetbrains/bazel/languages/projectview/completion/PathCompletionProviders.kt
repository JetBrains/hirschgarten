package org.jetbrains.bazel.languages.projectview.completion

import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionProvider
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.openapi.components.serviceOrNull
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileVisitor
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.startOffset
import com.intellij.util.PlatformIcons
import com.intellij.util.ProcessingContext
import org.jetbrains.bazel.config.isBazelProject
import org.jetbrains.bazel.config.rootDir
import org.jetbrains.bazel.languages.projectview.ProjectViewCodeInsightSupport
import org.jetbrains.bazel.languages.projectview.psi.sections.ProjectViewPsiSection
import org.jetbrains.bazel.sync.SyncCache

private fun Project.getRelativePaths(depthLimit: Int? = null, filter: (VirtualFile) -> Boolean): List<String> {
  val result = mutableListOf<VirtualFile>()
  val excludedRoots = this.serviceOrNull<ProjectViewCodeInsightSupport>()?.excludedRoots.orEmpty()
  val rootDir = rootDir
  val options =
    if (depthLimit != null) {
      arrayOf(VirtualFileVisitor.limit(depthLimit))
    } else {
      emptyArray()
    }
  VfsUtilCore.visitChildrenRecursively(
    rootDir,
    object : VirtualFileVisitor<Unit>(*options) {
      override fun visitFileEx(file: VirtualFile): Result {
        if (file in excludedRoots) return SKIP_CHILDREN
        if (filter(file)) result.add(file)
        return CONTINUE
      }
    },
  )
  return result.mapNotNull { VfsUtilCore.getRelativePath(it, rootDir) }
}

private const val DIRECTORIES_COMPLETION_DEPTH_LIMIT = 4

internal class DirectoriesCompletionProvider : CompletionProvider<CompletionParameters>() {
  private val pathsComputable =
    SyncCache.SyncCacheComputable { project ->
      project.getRelativePaths(depthLimit = DIRECTORIES_COMPLETION_DEPTH_LIMIT) { it.isDirectory }
    }

  override fun addCompletions(
    parameters: CompletionParameters,
    context: ProcessingContext,
    result: CompletionResultSet,
  ) {
    val project = parameters.position.project
    if (!project.isBazelProject) return
    val section = PsiTreeUtil.getParentOfType(parameters.position, ProjectViewPsiSection::class.java) ?: return
    val previousValues = section.getItems().map { it.text.trim() }.toSet()
    val paths = SyncCache.getInstance(project).get(pathsComputable).filter { !previousValues.contains(it) }

    val resultWithCustomPrefixMatcher = result.withPrefixMatcher(parameters.getPrefix())
    paths.forEach {
      resultWithCustomPrefixMatcher.addElement(
        LookupElementBuilder
          .create(it)
          .withIcon(PlatformIcons.FILE_ICON)
      )
    }
  }

  private fun CompletionParameters.getPrefix(): String =
    position.text.take(offset - position.startOffset).removePrefix("-")
}

internal class FiletypeCompletionProvider(val fileExtension: String) : CompletionProvider<CompletionParameters>() {
  private val pathsComputable =
    SyncCache.SyncCacheComputable { project ->
      project.getRelativePaths { it.name.endsWith(fileExtension) }
    }

  override fun addCompletions(
    parameters: CompletionParameters,
    context: ProcessingContext,
    result: CompletionResultSet,
  ) {
    val project = parameters.position.project
    if (!project.isBazelProject) return
    val section = PsiTreeUtil.getParentOfType(parameters.position, ProjectViewPsiSection::class.java) ?: return
    val previousValues = section.getItems().map { it.text.trim() }.toSet()
    val paths = SyncCache.getInstance(project).get(pathsComputable)
    val originalFileRelativePath = getOriginalFileRelativePath(parameters)
    paths.filter { !previousValues.contains(it) && it != originalFileRelativePath }.forEach {
      result.addElement(
        LookupElementBuilder
          .create(it)
          .withIcon(PlatformIcons.FILE_ICON),
      )
    }
  }
}

internal class ImportCompletionProvider : CompletionProvider<CompletionParameters>() {
  private val pathsComputable =
    SyncCache.SyncCacheComputable { project ->
      project.getRelativePaths { it.name.endsWith(".bazelproject") }
    }

  override fun addCompletions(
    parameters: CompletionParameters,
    context: ProcessingContext,
    result: CompletionResultSet,
  ) {
    val project = parameters.position.project
    if (!project.isBazelProject) return
    val originalFileRelativePath = getOriginalFileRelativePath(parameters)
    val paths = SyncCache.getInstance(project).get(pathsComputable).filter { it != originalFileRelativePath }

    result.addAllElements(paths.map { LookupElementBuilder.create(it) })
  }
}

private fun getOriginalFileRelativePath(parameters: CompletionParameters): String? =
  VfsUtilCore.getRelativePath(parameters.originalFile.virtualFile, parameters.position.project.rootDir)
