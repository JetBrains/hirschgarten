package org.jetbrains.bazel.languages.starlark.actions

import com.intellij.codeInsight.editorActions.CopyPastePreProcessor
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.RawText
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.bazel.languages.starlark.lexer.isEscapeSequence
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.isRaw
import org.jetbrains.bazel.languages.starlark.psi.ext.quote
import org.jetbrains.bazel.languages.starlark.psi.ext.stringContentsOffset
import org.jetbrains.bazel.languages.starlark.psi.ext.stringParts
import org.jetbrains.bazel.languages.starlark.psi.impl.StarlarkStringLiteralEscaper

internal class StarlarkStringLiteralCopyPasteProcessor : CopyPastePreProcessor {
  override fun preprocessOnCopy(file: PsiFile, startOffsets: IntArray, endOffsets: IntArray, text: String): String? {
    if (file !is StarlarkFile || startOffsets.size != 1) {
      return null
    }
    val selection = TextRange(startOffsets[0], endOffsets[0])
    if (selection.isEmpty || selection.length != text.length) {
      return null
    }
    val literal = findLiteral(file, selection) ?: return null
    if (literal.isRaw) {
      return null
    }

    val literalStart = literal.textRange.startOffset
    val cutsEscape = literal.stringParts.any { part ->
      val range = part.range.shiftRight(literalStart)
      part.isEscapeSequence && range.intersectsStrict(selection) && !selection.contains(range)
    }
    if (cutsEscape) {
      return null
    }

    val decoded = StringBuilder()
    StarlarkStringLiteralEscaper.decodeEscapes(text, decoded, IntArray(text.length + 1))
    return decoded.toString().takeIf { it != text }
  }

  override fun preprocessOnPaste(project: Project, file: PsiFile, editor: Editor, text: String, rawText: RawText?): String {
    if (file !is StarlarkFile) {
      return text
    }
    PsiDocumentManager.getInstance(project).commitDocument(editor.document)
    val selectionModel = editor.selectionModel
    val literal = findLiteral(file, TextRange(selectionModel.selectionStart, selectionModel.selectionEnd)) ?: return text
    if (literal.isRaw) {
      return text
    }
    return StarlarkStringLiteralEscaper.escape(text, literal.quote)
  }

  private fun findLiteral(file: PsiFile, range: TextRange): StarlarkStringLiteralExpression? {
    val literal = PsiTreeUtil.getParentOfType(file.findElementAt(range.startOffset), StarlarkStringLiteralExpression::class.java)
                  ?: return null
    val contents = literal.stringContentsOffset.shiftRight(literal.textRange.startOffset)
    return literal.takeIf { contents.contains(range) }
  }
}
