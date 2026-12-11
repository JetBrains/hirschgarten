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
import com.intellij.psi.util.childrenSequence
import com.intellij.psi.util.elementType
import com.intellij.psi.util.endOffset
import com.intellij.psi.util.parentOfType
import com.intellij.psi.util.parents
import com.intellij.psi.util.startOffset
import org.jetbrains.bazel.languages.starlark.elements.StarlarkQuote
import org.jetbrains.bazel.languages.starlark.elements.StarlarkTokenSets
import org.jetbrains.bazel.languages.starlark.lexer.isEscapeSequence
import org.jetbrains.bazel.languages.starlark.parser.generated.StarlarkTokenTypes
import org.jetbrains.bazel.languages.starlark.psi.StarlarkExpressionStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFunctionDeclaration
import org.jetbrains.bazel.languages.starlark.psi.StarlarkLoadValue
import org.jetbrains.bazel.languages.starlark.psi.StarlarkParenthesizedExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStatementList
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.isRaw
import org.jetbrains.bazel.languages.starlark.psi.ext.quote
import org.jetbrains.bazel.languages.starlark.psi.ext.stringContentsOffset
import org.jetbrains.bazel.languages.starlark.psi.ext.stringParts
import org.jetbrains.bazel.languages.starlark.psi.ext.textWithQuotes
import org.jetbrains.bazel.languages.starlark.psi.impl.StarlarkStringLiteralEscaper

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
    val literal = file.findElementAt(caretOffset.get())
                    ?.parentOfType<StarlarkStringLiteralExpression>() ?: return Result.Continue
    PsiDocumentManager.getInstance(file.project).commitDocument(document)
    var splitOffset = splitOffset(literal, caretOffset.get()) ?: return Result.Continue
    var literalStart = literal.startOffset
    val prefix = literal.text.removeSuffix(literal.textWithQuotes)
    val quote = literal.quote.quote

    if (literal.parent is StarlarkLoadValue || literal.isDocstring()) {
      if (literal.isRaw) {
        // raw literal keeps a backslash-newline pair in its value
        val text = literal.text
        val contents = literal.stringContentsOffset
        val offset = splitOffset - literalStart
        val left = StarlarkStringLiteralEscaper.escape(text.substring(contents.startOffset, offset), literal.quote)
        val right = StarlarkStringLiteralEscaper.escape(text.substring(offset, contents.endOffset), literal.quote)
        val opening = prefix.replace("r", "") + quote
        document.replaceString(literalStart, literal.endOffset, opening + left + LINE_CONTINUATION + right + quote)
        splitOffset = literalStart + opening.length + left.length
      }
      else {
        document.insertString(splitOffset, LINE_CONTINUATION)
      }
      editor.caretModel.moveToOffset(splitOffset + LINE_CONTINUATION.length)
      return Result.Stop
    }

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

    if (literal.isRaw) {
      val text = literal.text
      var start = offsetInLiteral
      while (start > contents.startOffset && text[start - 1] == '\\') start--
      return caretOffset - (offsetInLiteral - start) % 2
    }

    // split after an escape sequence, not in it
    val escape = literal.stringParts.firstOrNull {
      it.isEscapeSequence && it.range.startOffset < offsetInLiteral && offsetInLiteral < it.range.endOffset
    }
    return literal.startOffset + (escape?.range?.endOffset ?: offsetInLiteral)
  }

  private fun StarlarkStringLiteralExpression.isDocstring(): Boolean {
    val expression = parents(withSelf = true).first { it.parent !is StarlarkParenthesizedExpression }
    val statement = expression.parent as? StarlarkExpressionStatement ?: return false
    if (statement.expression != expression) return false
    val owner = statement.parent
    return when (owner) {
      is StarlarkFile -> owner.childrenSequence.filterIsInstance<StarlarkStatement>().firstOrNull() == statement
      is StarlarkStatementList -> owner.parent is StarlarkFunctionDeclaration && owner.statements.firstOrNull() == statement
      else -> false
    }
  }

  private fun PsiElement.isOperandOfStrongerOperator(): Boolean =
    STRONGER_OPERATORS_BEFORE.contains(PsiTreeUtil.prevVisibleLeaf(this)?.elementType) ||
    STRONGER_OPERATORS_AFTER.contains(PsiTreeUtil.nextVisibleLeaf(this)?.elementType)

  private fun PsiElement.isInsideBrackets(): Boolean {
    val start = startOffset
    return parents(withSelf = false).any { ancestor ->
      var depth = 0
      for (child in ancestor.childrenSequence.takeWhile { it.startOffset < start }) {
        when (child.elementType) {
          in StarlarkTokenSets.OPEN_BRACKETS -> depth++
          in StarlarkTokenSets.CLOSE_BRACKETS -> depth--
        }
      }
      depth > 0
    }
  }
}

private const val LINE_CONTINUATION = "\\\n"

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
