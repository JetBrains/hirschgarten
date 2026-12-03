package org.jetbrains.bazel.languages.starlark.references

import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.isFile
import com.intellij.psi.ElementManipulators
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiReferenceBase
import com.intellij.psi.util.parentOfType
import com.intellij.util.IconUtil
import com.intellij.util.PlatformIcons
import com.intellij.util.containers.reverse
import org.jetbrains.bazel.commons.constants.Constants.BUILD_FILE_NAMES
import org.jetbrains.bazel.config.isBazelProject
import org.jetbrains.bazel.label.Canonical
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.label.Package
import org.jetbrains.bazel.label.ResolvedLabel
import org.jetbrains.bazel.label.SingleTarget
import org.jetbrains.bazel.languages.starlark.completion.getCompletionLookupElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkListLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkLoadStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.bazel.enclosingAttribute
import org.jetbrains.bazel.languages.starlark.psi.ext.bazel.isUseExtensionArgument
import org.jetbrains.bazel.languages.starlark.psi.ext.isLoadedFileName
import org.jetbrains.bazel.languages.starlark.psi.ext.keywordArgumentByValue
import org.jetbrains.bazel.languages.starlark.psi.ext.stringContents
import org.jetbrains.bazel.languages.starlark.rename.StarlarkStringLiteralManipulator
import org.jetbrains.bazel.languages.starlark.repomapping.canonicalRepoNameToPath
import org.jetbrains.bazel.languages.starlark.repomapping.findContainingBazelRepo
import org.jetbrains.bazel.languages.starlark.repomapping.toShortString
import org.jetbrains.bazel.target.targetStorage
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.relativeToOrNull

// Tested in ExternalRepoResolveTest
internal class BazelLabelReference(element: StarlarkStringLiteralExpression, soft: Boolean) :
  PsiReferenceBase<StarlarkStringLiteralExpression>(element, TextRange(0, element.textLength), soft) {
  override fun resolve(): PsiElement? {
    val project = element.project
    if (!project.isBazelProject || element.keywordArgumentByValue("name") != null) return null
    val label = Label.parseOrNull(element.stringContents) ?: return null
    val acceptOnlyFileTarget = element.parentOfType<StarlarkLoadStatement>() != null
    return resolveLabel(project, label, element.containingFile.originalFile.virtualFile, acceptOnlyFileTarget)
  }

  override fun getVariants(): Array<LookupElement> {
    if (!element.project.isBazelProject || element.keywordArgumentByValue("name") != null) return emptyArray()

    if (isFileCompletionLocation()) return fileCompletion()
    if (isTargetCompletionLocation()) return targetCompletion()
    if (element.isLoadedFileName) return loadFilenameCompletion()
    if (element.isUseExtensionArgument()) return loadFilenameCompletion()

    return emptyArray()
  }

  override fun bindToElement(element: PsiElement): PsiElement? {
    val file = (element as? PsiFile)?.virtualFile ?: return null
    val filePath = Path(file.path)
    val repo = findContainingBazelRepo(file) ?: return null
    val repoPath = Path(repo.path)
    val packagePath = findBuildFilePathFor(file, repo)?.parent?.path?.let { Path.of(it) }
                      ?: return null

    val packageName = packagePath.relativeToOrNull(repoPath)?.invariantSeparatorsPathString ?: return null
    val targetName = filePath.relativeToOrNull(packagePath)?.invariantSeparatorsPathString ?: return null
    val canonicalRepoNameToPath = element.project.canonicalRepoNameToPath
    val label =
      ResolvedLabel(
        repo = Canonical.createCanonicalOrMain(canonicalRepoNameToPath.reverse()[repoPath] ?: return null),
        packagePath = Package(packageName.split("/")),
        target = SingleTarget(targetName),
      )

    val range = StarlarkStringLiteralManipulator().getRangeInElement(this.element)
    val newContent = label.toShortString(element.project)
    return ElementManipulators.getManipulator(this.element)?.handleContentChange(this.element, range, newContent)
  }

  override fun handleElementRename(newElementName: String): PsiElement {
    val newContent = buildNewLabelContent(element.stringContents, newElementName)
    val range = ElementManipulators.getValueTextRange(element)
    return ElementManipulators.getManipulator(element)?.handleContentChange(element, range, newContent) ?: element
  }

  private fun buildNewLabelContent(oldContent: String, newFilename: String): String {
    val label = Label.parseOrNull(oldContent)
    val fileNameIndex =
      if (label != null && oldContent.contains(":")) {
        oldContent.lastIndexOf(':') + 1 + label.target.toString().lastIndexOf('/')
      }
      else {
        oldContent.lastIndexOf('/')
      }
    return if (fileNameIndex >= 0) oldContent.take(fileNameIndex + 1) + newFilename else newFilename
  }

  // Checks whether it is the value of "src", "srcs" or "hdrs".
  private fun isFileCompletionLocation(): Boolean = element.enclosingAttribute?.name in listOf("src", "srcs", "hdrs")

  // Returns an array of all files (excluding BUILD ones) from the current directory and its
  // subdirectories, excluding subpackages — that is, subdirectories that contain a BUILD file.
  private fun fileCompletion(): Array<LookupElement> {
    val currentDirectory = element.containingFile.originalFile.virtualFile.parent
    val allFiles = mutableListOf<VirtualFile>()
    val projectFileIndex = ProjectFileIndex.getInstance(element.project)
    searchForAllFiles(projectFileIndex, currentDirectory, allFiles)

    // `VfsUtilCore.getRelativePath` can return null in the following two cases:
    // 1. The two arguments (file and ancestor) belong to different file systems.
    // 2. The second argument is not an ancestor of the first one.
    // However, since the first argument is created by traversing down the directory
    // tree starting from the second one, neither of these conditions should occur.
    val lookupElements =
      allFiles
        .mapNotNull {
          val elementName = VfsUtilCore.getRelativePath(it, currentDirectory) ?: return@mapNotNull null
          getCompletionLookupElement(elementName, IconUtil.getIcon(it, 0, element.project))
        }.toTypedArray()
    return lookupElements
  }

  private fun searchForAllFiles(
    index: ProjectFileIndex,
    currentDirectory: VirtualFile,
    allFiles: MutableList<VirtualFile>,
  ) {
    if (index.isExcluded(currentDirectory)) return
    val children = currentDirectory.children
    for (child in children) {
      if (child.isFile && !child.isBazelFile()) {
        allFiles.add(child)
      }
      else if (child.isDirectory) {
        if (findBuildFile(child) == null) {
          searchForAllFiles(index, child, allFiles)
        }
      }
    }
  }

  private fun VirtualFile.isBazelFile(): Boolean = BUILD_FILE_NAMES.any { name == it }

  private fun isTargetCompletionLocation(): Boolean { // TODO: Correct target completion location validation.
    val parent = element.parent ?: return false
    return parent is StarlarkListLiteralExpression
  }

  private fun targetCompletion(): Array<LookupElement> {
    val project = element.project
    return project.targetStorage
      .allTargetShortLabels
      .map { getCompletionLookupElement(it, PlatformIcons.PACKAGE_ICON) }
      .toTypedArray()
  }

  private fun loadFilenameCompletion(): Array<LookupElement> {
    val repoNameToBzlFiles = getCanonicalRepoNameToBzlFiles(element.project)
    val lookupElements = mutableListOf<LookupElement>()
    for ((_, bzlFiles) in repoNameToBzlFiles) {
      for (label in bzlFiles) {
        lookupElements.add(
          getCompletionLookupElement(
            label.toShortString(element.project),
            PlatformIcons.FILE_ICON,
          ),
        )
      }
    }
    return lookupElements.toTypedArray()
  }

  companion object {
  }
}
