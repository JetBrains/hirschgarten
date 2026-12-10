package org.jetbrains.bazel.languages.starlark.indentation

import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegate
import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegate.Result
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.actionSystem.EditorActionHandler
import com.intellij.openapi.util.Ref
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.elementType
import com.intellij.psi.util.endOffset
import com.intellij.psi.util.startOffset
import org.jetbrains.bazel.languages.starlark.elements.StarlarkQuote
import org.jetbrains.bazel.languages.starlark.elements.StarlarkTokenSets
import org.jetbrains.bazel.languages.starlark.lexer.isEscapeSequence
import org.jetbrains.bazel.languages.starlark.parser.generated.StarlarkTokenTypes
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.quote
import org.jetbrains.bazel.languages.starlark.psi.ext.stringContentsOffset
import org.jetbrains.bazel.languages.starlark.psi.ext.stringParts
import org.jetbrains.bazel.languages.starlark.psi.ext.textWithQuotes

internal class StarlarkStringSplitEnterHandler : EnterHandlerDelegate {
  override fun preprocessEnter(
    file: PsiFile,
    editor: Editor,
    caretOffset: Ref<Int>,
    caretAdvance: Ref<Int>,
    dataContext: DataContext,
    originalHandler: EditorActionHandler?,
  ): Result {
    if (file !is StarlarkFile) {
      return Result.Continue
    }
    val document = editor.document
    val literal = PsiTreeUtil.getParentOfType(file.findElementAt(caretOffset.get()), StarlarkStringLiteralExpression::class.java)
                  ?: return Result.Continue
    PsiDocumentManager.getInstance(file.project).commitDocument(document)
    var splitOffset = splitOffset(literal, caretOffset.get()) ?: return Result.Continue
    var literalStart = literal.startOffset
    val prefix = literal.text.removeSuffix(literal.textWithQuotes)
    val quote = literal.quote.quote

    // starlark has no implicit string concatenation, so the two literals are joined with "+",
    // parens keep statement open outside brackets and keep operands of a stronger operator together
    if (!literal.isInsideBrackets() || literal.isOperandOfStrongerOperator()) {
      document.insertString(literal.endOffset, ")")
      document.insertString(literalStart, "(")
      literalStart++
      splitOffset++
    }

    val lineStart = document.getLineStartOffset(document.getLineNumber(literalStart))
    val indent = document.charsSequence.subSequence(lineStart, literalStart)
      .map { if (it == '\t') it else ' ' }
      .joinToString("")
    val nextLineStart = "$quote +\n$indent$prefix$quote"
    document.insertString(splitOffset, nextLineStart)
    editor.caretModel.moveToOffset(splitOffset + nextLineStart.length)
    return Result.Stop
  }

  private fun splitOffset(literal: StarlarkStringLiteralExpression, caretOffset: Int): Int? {
    if (literal.quote.isTriple || literal.quote == StarlarkQuote.UNQUOTED) {
      return null
    }
    val contents = literal.stringContentsOffset
    if (contents.endOffset == literal.textLength) {
      return null
    }
    val offsetInLiteral = caretOffset - literal.startOffset
    if (offsetInLiteral !in contents.startOffset..contents.endOffset) {
      return null
    }

    // split after an escape sequence, not in it
    val escape = literal.stringParts.firstOrNull {
      it.isEscapeSequence && it.range.startOffset < offsetInLiteral && offsetInLiteral < it.range.endOffset
    }
    return literal.startOffset + (escape?.range?.endOffset ?: offsetInLiteral)
  }

  private fun PsiElement.isOperandOfStrongerOperator(): Boolean =
    STRONGER_OPERATORS_BEFORE.contains(PsiTreeUtil.prevVisibleLeaf(this)?.elementType) ||
    STRONGER_OPERATORS_AFTER.contains(PsiTreeUtil.nextVisibleLeaf(this)?.elementType)

  private fun PsiElement.isInsideBrackets(): Boolean {
    val start = startOffset
    return generateSequence(parent) { if (it is PsiFile) null else it.parent }.any { ancestor ->
      var depth = 0
      for (child in ancestor.node.getChildren(null)) {
        if (child.startOffset >= start) break
        when (child.elementType) {
          in StarlarkTokenSets.OPEN_BRACKETS -> depth++
          in StarlarkTokenSets.CLOSE_BRACKETS -> depth--
        }
      }
      depth > 0
    }
  }
}

private val STRONGER_OPERATORS_BEFORE = TokenSet.create(
  StarlarkTokenTypes.MULT,
  StarlarkTokenTypes.DIV,
  StarlarkTokenTypes.FLOORDIV,
  StarlarkTokenTypes.PERC,
  StarlarkTokenTypes.MINUS,
  StarlarkTokenTypes.TILDE,
)

private val STRONGER_OPERATORS_AFTER = TokenSet.create(
  StarlarkTokenTypes.MULT,
  StarlarkTokenTypes.DIV,
  StarlarkTokenTypes.FLOORDIV,
  StarlarkTokenTypes.PERC,
  StarlarkTokenTypes.DOT,
  StarlarkTokenTypes.LBRACKET,
  StarlarkTokenTypes.LPAR,
)
