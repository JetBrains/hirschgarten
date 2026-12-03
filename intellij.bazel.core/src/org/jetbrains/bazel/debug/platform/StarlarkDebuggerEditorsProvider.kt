package org.jetbrains.bazel.debug.platform

import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.util.parentOfTypes
import com.intellij.psi.util.parents
import com.intellij.xdebugger.evaluation.XDebuggerEditorsProviderBase
import org.jetbrains.bazel.languages.starlark.StarlarkFileType
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStatementList

internal class StarlarkDebuggerEditorsProvider : XDebuggerEditorsProviderBase() {
  override fun getFileType(): FileType = StarlarkFileType

  override fun createExpressionCodeFragment(
    project: Project,
    text: String,
    context: PsiElement?,
    isPhysical: Boolean,
  ): PsiFile {
    val content = text.trim()
    return StarlarkExpressionCodeFragment(project, "fragment", content, context)
  }

  override fun getContextElement(
    file: VirtualFile,
    offset: Int,
    project: Project,
  ): PsiElement? =
    FileDocumentManager.getInstance().getDocument(file)?.let { document ->
      PsiDocumentManager.getInstance(project).getPsiFile(document)?.findInterestingElement(document, offset)
    }

  private fun PsiFile.findInterestingElement(document: Document, initialOffset: Int): PsiElement? {
    var cursor = initialOffset
    if (0 <= cursor && cursor < document.textLength) {
      val lineEndOffset = document.getLineEndOffset(document.getLineNumber(cursor))
      do {
        val element = this.findElementAt(cursor) ?: break
        if (element !is PsiWhiteSpace && element !is PsiComment) {
          return element.getStatement()
        }
        cursor = element.textRange.endOffset
      } while (cursor < lineEndOffset)
    }
    return null
  }

  /** The ancestor of this element that is a direct child of the nearest file or statement list. */
  private fun PsiElement.getStatement(): PsiElement? {
    val container = parentOfTypes(StarlarkFile::class, StarlarkStatementList::class, withSelf = true) ?: return null
    return parents(withSelf = false).firstOrNull { it.parent == container }
  }
}
