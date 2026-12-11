package org.jetbrains.bazel.languages.starlark.lexer

import com.intellij.lexer.LexerBase
import com.intellij.openapi.util.TextRange
import com.intellij.psi.StringEscapesTokenTypes
import com.intellij.psi.tree.IElementType
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.elements.StarlarkQuote

@ApiStatus.Internal
class StarlarkStringLiteralLexer(private val literalType: IElementType) : LexerBase() {
  private var buffer: CharSequence = ""
  private var bufferEnd = 0
  private var tokens: List<Token> = emptyList()
  private var tokenIndex = 0

  private class Token(val start: Int, val end: Int, val type: IElementType)

  override fun start(buffer: CharSequence, startOffset: Int, endOffset: Int, initialState: Int) {
    this.buffer = buffer
    bufferEnd = endOffset
    tokens = tokenize(startOffset, endOffset)
    tokenIndex = 0
  }

  private fun tokenize(startOffset: Int, endOffset: Int): List<Token> {
    val literal = buffer.subSequence(startOffset, endOffset).toString()
    val prefixLength = literal.takeWhile { it != '\'' && it != '"' }.length
    val quoted = literal.substring(prefixLength)
    val quote = StarlarkQuote.ofString(quoted)
    if (quote == StarlarkQuote.UNQUOTED) {
      return listOf(Token(startOffset, endOffset, literalType))
    }

    val contents = quote.rangeWithinQuotes(quoted).shiftRight(startOffset + prefixLength)
    val isRaw = 'r' in literal.substring(0, prefixLength)
    val tokens = mutableListOf<Token>()

    fun add(range: TextRange, type: IElementType) {
      if (range.isEmpty) return
      val last = tokens.lastOrNull()
      if (last != null && last.type == literalType && type == literalType) {
        tokens[tokens.lastIndex] = Token(last.start, range.endOffset, literalType)
      }
      else {
        tokens += Token(range.startOffset, range.endOffset, type)
      }
    }

    add(TextRange(startOffset, contents.startOffset), literalType)
    for (part in StarlarkStringPart.fromText(buffer, contents, isRaw)) {
      val type = when (part) {
        is StarlarkStringPart.Text -> literalType
        is StarlarkStringPart.Escape, is StarlarkStringPart.LineContinuation -> StringEscapesTokenTypes.VALID_STRING_ESCAPE_TOKEN
        is StarlarkStringPart.InvalidEscape -> StringEscapesTokenTypes.INVALID_CHARACTER_ESCAPE_TOKEN
      }
      add(part.range, type)
    }
    add(TextRange(contents.endOffset, endOffset), literalType)
    return tokens
  }

  override fun getState(): Int = 0

  override fun getTokenType(): IElementType? = tokens.getOrNull(tokenIndex)?.type

  override fun getTokenStart(): Int = tokens.getOrNull(tokenIndex)?.start ?: bufferEnd

  override fun getTokenEnd(): Int = tokens.getOrNull(tokenIndex)?.end ?: bufferEnd

  override fun advance() {
    tokenIndex++
  }

  override fun getBufferSequence(): CharSequence = buffer

  override fun getBufferEnd(): Int = bufferEnd
}
