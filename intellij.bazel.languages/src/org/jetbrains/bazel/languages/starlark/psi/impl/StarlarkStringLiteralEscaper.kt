package org.jetbrains.bazel.languages.starlark.psi.impl

import com.intellij.openapi.util.TextRange
import com.intellij.psi.LiteralTextEscaper
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.elements.StarlarkQuote
import org.jetbrains.bazel.languages.starlark.lexer.StarlarkStringPart
import org.jetbrains.bazel.languages.starlark.lexer.scanStarlarkStringContents
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.isRaw
import org.jetbrains.bazel.languages.starlark.psi.ext.quote

/**
 * Maps between the source text of a Starlark string literal and its decoded value, so that
 * languages injected into the literal see the actual string value and can map offsets back.
 *
 * It decodes escape sequences that Bazel accepts, as [scanStarlarkStringContents] finds them.
 * An invalid escape sequence stays as it is, as Bazel stores it. Raw strings (`r"..."`) are not decoded at all.
 *
 * The companion also provides the inverse operation, [escape], which is used when the contents of a literal are
 * replaced.
 */
@ApiStatus.Internal
class StarlarkStringLiteralEscaper(host: StarlarkStringLiteralExpression) :
  LiteralTextEscaper<StarlarkStringLiteralExpression>(host) {
  /** For every offset in the decoded text, the corresponding offset in the (sub-)text of the host. */
  private var outSourceOffsets: IntArray = IntArray(0)
  private var decodedLength: Int = 0

  override fun decode(rangeInsideHost: TextRange, outChars: StringBuilder): Boolean {
    val subText = rangeInsideHost.substring(myHost.text)
    val outStart = outChars.length
    outSourceOffsets = IntArray(subText.length + 1)
    if (myHost.isRaw) {
      outChars.append(subText)
      for (i in 0..subText.length) outSourceOffsets[i] = i
    }
    else {
      decodeEscapes(subText, outChars, outSourceOffsets)
    }
    decodedLength = outChars.length - outStart
    return true
  }

  override fun getOffsetInHost(offsetInDecoded: Int, rangeInsideHost: TextRange): Int {
    if (offsetInDecoded !in 0..decodedLength) return -1
    val result = outSourceOffsets[offsetInDecoded]
    return rangeInsideHost.startOffset + minOf(result, rangeInsideHost.length)
  }

  override fun isOneLine(): Boolean = !myHost.quote.isTriple

  companion object {
    fun decodeEscapes(
      source: String,
      outChars: StringBuilder,
      sourceOffsets: IntArray,
    ) {
      val outStart = outChars.length

      fun append(char: Char, sourceIndex: Int) {
        sourceOffsets[outChars.length - outStart] = sourceIndex
        outChars.append(char)
      }

      fun appendSource(range: TextRange) {
        for (index in range.startOffset until range.endOffset) append(source[index], index)
      }

      for (part in scanStarlarkStringContents(source, TextRange(0, source.length), isRaw = false)) {
        when (part) {
          is StarlarkStringPart.Text -> appendSource(part.range)
          is StarlarkStringPart.Escape -> append(part.value, part.range.startOffset)
          is StarlarkStringPart.LineContinuation -> Unit
          is StarlarkStringPart.InvalidEscape -> part.value?.let { append(it, part.range.startOffset) } ?: appendSource(part.range)
        }
      }
      sourceOffsets[outChars.length - outStart] = source.length
    }

    /**
     * Whether [content] can be the contents of a raw string literal with the given [quote] without changing its value.
     *
     * In a raw string, a backslash before a quote prevents the quote from terminating the literal, but both characters
     * remain part of the value. Hence, a quote that would terminate the literal cannot be represented, and neither can
     * a trailing backslash (which would escape the closing quote) or, in single-quoted literals, a line break.
     */
    fun isRepresentableAsRaw(content: String, quote: StarlarkQuote): Boolean {
      val quoteChar = quote.quote.firstOrNull() ?: return false
      if (content.endsWith('\\') || content.endsWith(quoteChar)) return false
      if (!quote.isTriple && (content.contains('\n') || content.contains('\r'))) return false
      var index = 0
      var consecutiveQuotes = 0
      while (index < content.length) {
        val char = content[index]
        if (char == '\\' && index + 1 < content.length && content[index + 1] == '\\') {  // The first backslash escapes the second
          index += 2
          consecutiveQuotes = 0
          continue
        }
        if (char == '\\' && index + 1 < content.length && content[index + 1] == quoteChar) {  // The quote is escaped
          index += 2
          consecutiveQuotes = 0
          continue
        }
        consecutiveQuotes = if (char == quoteChar) consecutiveQuotes + 1 else 0
        if (consecutiveQuotes == quote.quote.length) return false
        index++
      }
      return true
    }

    /** Escapes [content] so that it can be placed between the given [quote]s of a non-raw string literal. */
    fun escape(content: String, quote: StarlarkQuote): String {
      val quoteChar = quote.quote.firstOrNull()
      val result = StringBuilder(content.length)
      content.forEachIndexed { index, char ->
        when {
          char == '\\' -> result.append("\\\\")
          char == '\n' && !quote.isTriple -> result.append("\\n")
          char == '\r' && !quote.isTriple -> result.append("\\r")
          char == quoteChar && (!quote.isTriple || closesTripleQuote(content, index, quoteChar)) -> result.append('\\').append(char)
          else -> result.append(char)
        }
      }
      return result.toString()
    }

    /**
     * Inside a triple-quoted string, a quote character only needs escaping if it starts a run of three quotes
     * or if it is the last character (as it would then merge with the closing triple quote).
     */
    private fun closesTripleQuote(
      content: String,
      index: Int,
      quoteChar: Char,
    ): Boolean =
      index == content.lastIndex ||
      (index + 2 < content.length && content[index + 1] == quoteChar && content[index + 2] == quoteChar)
  }
}
