package org.jetbrains.bazel.languages.starlark.references

import com.intellij.codeInsight.completion.CompletionUtilCore
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.ElementManipulators
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementResolveResult
import com.intellij.psi.PsiFileSystemItem
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiPolyVariantReferenceBase
import com.intellij.psi.ResolveResult
import com.intellij.psi.impl.source.resolve.ResolveCache
import com.intellij.util.IconUtil
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.commons.constants.Constants.BUILD_FILE_NAMES
import org.jetbrains.bazel.languages.starlark.completion.getCompletionLookupElement
import org.jetbrains.bazel.languages.starlark.globbing.GlobPatternValidator
import org.jetbrains.bazel.languages.starlark.globbing.StarlarkGlobCall
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.decodedText
import org.jetbrains.bazel.languages.starlark.psi.ext.stringContents

/**
 * The reference of a pattern in the include list or the exclude list of a `glob` call.
 * An include pattern resolves to the files that it matches and that the exclude patterns keep.
 * An exclude pattern resolves to the files of the package that it matches.
 */
@ApiStatus.Internal
class StarlarkGlobPatternReference internal constructor(element: StarlarkStringLiteralExpression, private val glob: StarlarkGlobCall) :
  PsiPolyVariantReferenceBase<StarlarkStringLiteralExpression>(element, TextRange(0, element.textLength), true) {

  override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> =
    ResolveCache.getInstance(element.project).resolveWithCaching(this, Resolver, false, incompleteCode)

  private object Resolver : ResolveCache.PolyVariantResolver<StarlarkGlobPatternReference> {
    override fun resolve(reference: StarlarkGlobPatternReference, incompleteCode: Boolean): Array<ResolveResult> =
      reference.resolveFiles()
  }

  private fun resolveFiles(): Array<ResolveResult> {
    val pattern = element.decodedText ?: return ResolveResult.EMPTY_ARRAY
    val files = if (glob.isExcludeLiteral(element)) glob.excludePatternFiles(pattern) else glob.includePatternFiles(pattern)
    val manager = PsiManager.getInstance(element.project)
    return files
      .mapNotNull { if (it.isDirectory) manager.findDirectory(it) else manager.findFile(it) }
      .map { PsiElementResolveResult(it) }
      .toTypedArray()
  }

  /**
   * A pattern without a wildcard names one file, so it refers to that file in both lists, also when an exclude pattern removes it.
   * A wildcard include pattern refers to the files that it resolves to.
   * A wildcard exclude pattern is no usage of the files that it matches, so it refers to no file.
   */
  override fun isReferenceTo(element: PsiElement): Boolean {
    val pattern = myElement.decodedText ?: return false
    if (GlobPatternValidator.isWildcardFree(pattern)) {
      val file = (element as? PsiFileSystemItem)?.virtualFile ?: return false
      return glob.exactPathFile(pattern) == file
    }
    return !glob.isExcludeLiteral(myElement) && super.isReferenceTo(element)
  }

  /**
   * Renames the last segment of a pattern without a wildcard, because such a pattern names one file.
   * A pattern with a wildcard does not change, also when it matches only one file.
   * The check and the new text use the decoded pattern, so an escape sequence cannot hide a wildcard or a separator.
   */
  override fun handleElementRename(newElementName: String): PsiElement {
    val pattern = element.decodedText ?: return element
    if (!GlobPatternValidator.isWildcardFree(pattern)) return element
    val newPattern = pattern.substringBeforeLast('/', missingDelimiterValue = "").let { if (it.isEmpty()) newElementName else "$it/$newElementName" }
    val range = ElementManipulators.getValueTextRange(element)
    return ElementManipulators.getManipulator(element)?.handleContentChange(element, range, newPattern) ?: element
  }

  override fun bindToElement(element: PsiElement): PsiElement = myElement

  /**
   * Returns the files and the directories of one directory level, as patterns relative to the package.
   * The level is the directory part of the text before the caret, so `"src/ma"` gives the children of `src`.
   * A directory item ends with `/` and starts the completion of the next level.
   * The completion skips the subpackages and the excluded directories, because a glob does not go into them.
   * It also skips the BUILD files, as the completion of `srcs` does.
   * A directory part with a wildcard gives no item.
   */
  override fun getVariants(): Array<Any> {
    val typedText = element.stringContents.substringBefore(CompletionUtilCore.DUMMY_IDENTIFIER_TRIMMED)
    val directoryPath = typedText.substringBeforeLast('/', missingDelimiterValue = "")
    val packageDirectory = element.containingFile.originalFile.virtualFile?.parent ?: return emptyArray()
    val index = ProjectFileIndex.getInstance(element.project)

    var directory = packageDirectory
    if (directoryPath.isNotEmpty()) {
      for (segment in directoryPath.split('/')) {
        if (segment.isEmpty() || segment == "." || segment == ".." || !GlobPatternValidator.isWildcardFree(segment)) return emptyArray()
        directory = directory.findChild(segment)?.takeIf { it.isDirectory && findBuildFile(it) == null } ?: return emptyArray()
      }
    }
    if (index.isExcluded(directory)) return emptyArray()

    val pathPrefix = if (directoryPath.isEmpty()) "" else "$directoryPath/"
    return directory.children
      .mapNotNull { child -> lookupElement(child, pathPrefix, index) }
      .toTypedArray()
  }

  private fun lookupElement(child: VirtualFile, pathPrefix: String, index: ProjectFileIndex): LookupElement? {
    val icon = IconUtil.getIcon(child, 0, element.project)
    return when {
      child.isDirectory ->
        if (findBuildFile(child) != null || index.isExcluded(child)) null
        else getCompletionLookupElement("$pathPrefix${child.name}/", icon, isExpressionFinished = false)
      child.name in BUILD_FILE_NAMES -> null
      else -> getCompletionLookupElement("$pathPrefix${child.name}", icon)
    }
  }
}
