package org.jetbrains.bazel.languages.starlark.psi.ext

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.impl.source.tree.LeafElement
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.elements.StarlarkQuote
import org.jetbrains.bazel.languages.starlark.parser.generated.StarlarkTokenTypes
import org.jetbrains.bazel.languages.starlark.psi.StarlarkKeywordArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkListLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkSequenceExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.rename.StarlarkElementGenerator
import java.nio.charset.StandardCharsets.UTF_8

@get:ApiStatus.Internal
val StarlarkKeywordArgumentExpression.stringContents: String?
  get() = (expression as? StarlarkStringLiteralExpression)?.stringContents

/** The source text between the quotes. Escape sequences stay as they are. For the value, use [decodedValue]. */
@get:ApiStatus.Internal
val StarlarkStringLiteralExpression.stringContents: String
  get() = quote.unwrap(textWithQuotes)

@get:ApiStatus.Internal
val StarlarkStringLiteralExpression.stringContentsOffset: TextRange
  get() = quote.rangeWithinQuotes(textWithQuotes).shiftRight(rawPrefixLength)

@get:ApiStatus.Internal
val StarlarkStringLiteralExpression.quote: StarlarkQuote
  get() = StarlarkQuote.ofString(textWithQuotes)

@get:ApiStatus.Internal
val StarlarkStringLiteralExpression.textWithQuotes: String
  get() = text.drop(rawPrefixLength)

@get:ApiStatus.Internal
val StarlarkStringLiteralExpression.isRaw: Boolean
  get() = text.take(rawPrefixLength).contains('r')

@get:ApiStatus.Internal
val StarlarkStringLiteralExpression.stringToken: LeafElement
  get() = node.firstChildNode as LeafElement

/**
 * The value that Bazel's lexer gives the literal, or null for a literal it cannot read:
 * https://github.com/bazelbuild/bazel/blob/6df8716a2497d1d084c2149b12719f8c4b7aff4e/src/main/java/net/starlark/java/syntax/Lexer.java
 *
 * An invalid escape sequence stays as '\' + the escaped character, because Bazel reports a lexer error but still
 * stores that value in the STRING token.
 */
@get:ApiStatus.Internal
val StarlarkStringLiteralExpression.decodedValue: String?
  get() {
    val literal = parseLiteral(text) ?: return null
    return decodeContent(literal.content, literal.quote.quote.first(), literal.isRaw, literal.quote.isTriple)
  }

/**
 * The value of the literal as Unicode text, or null for a literal that Bazel's lexer cannot read.
 * [decodedValue] holds one char for each UTF-8 byte, as Bazel stores a string, but a file name is Unicode text.
 */
@get:ApiStatus.Internal
val StarlarkStringLiteralExpression.decodedText: String?
  get() = decodedValue?.let { value -> String(ByteArray(value.length) { value[it].code.toByte() }, UTF_8) }

@get:ApiStatus.Internal
val StarlarkSequenceExpression.allStringContents: List<String>
  get() = allStringLiterals.map { it.stringContents }

@get:ApiStatus.Internal
val StarlarkSequenceExpression.allStringLiterals: List<StarlarkStringLiteralExpression>
  get() = elements.filterIsInstance<StarlarkStringLiteralExpression>()

@ApiStatus.Internal
fun StarlarkListLiteralExpression.insertString(toInsert: String) {
  val generator = StarlarkElementGenerator(project)
  val add = generator.createStringLiteralExpression(toInsert)
  val next = node.findChildByType(StarlarkTokenTypes.LBRACKET)
    ?.let { bracket -> generateSequence(bracket.treeNext) { it.treeNext }.firstOrNull { it !is PsiWhiteSpace } }
  if (next == null) {
    node.addChild(add)
    return
  }
  val whitespaceToAdd = (next.treePrev as? PsiWhiteSpace)?.text
  node.addChild(add, next)
  node.addChild(generator.createTokenType(","), next)
  whitespaceToAdd?.let { node.addLeaf(StarlarkTokenTypes.SPACE, it, next) }
}

private const val OCTAL_SHIFT = 3
private const val MAX_OCTAL_ESCAPE_LENGTH = 3
private const val BYTE_MAX_VALUE = 0xff

private val StarlarkStringLiteralExpression.rawPrefixLength: Int
  get() {
    val prefix = text.takeWhile { !it.isQuote() }
    return if (prefix in ALLOWED_STRING_PREFIXES) prefix.length else 0
  }

private fun Char.isQuote(): Boolean = this == '\'' || this == '"'

private val ALLOWED_STRING_PREFIXES = setOf("", "r", "b", "rb", "br") // capital letters are not allowed here in Starlark

private data class QuotedText(val content: String, val quote: StarlarkQuote, val isRaw: Boolean)

private fun parseLiteral(text: String): QuotedText? {
  val isRaw = text.startsWith('r') && text.getOrNull(1)?.isQuote() == true
  val quotedText = text.drop(if (isRaw) 1 else 0)
  val quote = StarlarkQuote.ofString(quotedText)
  if (quote == StarlarkQuote.UNQUOTED) return null
  if (quotedText.length < quote.quote.length * 2) return null
  if (!quotedText.endsWith(quote.quote)) return null
  return QuotedText(quote.unwrap(quotedText), quote, isRaw)
}

private fun decodeContent(text: String, quote: Char, isRaw: Boolean, isTripleQuoted: Boolean): String {
  val literal = StringBuilder()
  var index = 0

  while (index < text.length) {
    val c = text[index]
    index++

    when (c) {
      '\n' -> if (isTripleQuoted) literal.appendByte('\n'.code) else return literal.toString()

      '\\' -> {
        if (index == text.length) return literal.toString()

        if (isRaw) {
          literal.appendByte('\\'.code)
          when {
            text[index] == '\r' && text.getOrNull(index + 1) == '\n' -> {
              literal.appendByte('\n'.code)
              index += 2
            }
            text[index] == '\r' || text[index] == '\n' -> {
              literal.appendByte('\n'.code)
              index += 1
            }
            else -> {
              index = literal.appendUtf8CodePoint(text, index)
            }
          }
        } else {
          val escaped = text[index]
          index++
          when (escaped) {
            '\r' -> if (text.getOrNull(index) == '\n') index += 1
            '\n' -> Unit
            'a' -> literal.appendByte(0x07)
            'b' -> literal.appendByte('\b'.code)
            'f' -> literal.appendByte('\u000C'.code)
            'n' -> literal.appendByte('\n'.code)
            'r' -> literal.appendByte('\r'.code)
            't' -> literal.appendByte('\t'.code)
            'v' -> literal.appendByte(0x0B)
            '\\' -> literal.appendByte('\\'.code)
            '\'' -> literal.appendByte('\''.code)
            '"' -> literal.appendByte('"'.code)
            in '0'..'7' -> {
              val octal = readOctalEscape(text, escaped, index)
              literal.appendByte(octal.value and BYTE_MAX_VALUE)
              index = octal.endOffset
            }
            else -> {
              literal.appendByte('\\'.code)
              index = literal.appendUtf8CodePoint(text, index - 1)
            }
          }
        }
      }

      '\'', '"' -> if (!isTripleQuoted && c == quote) return literal.toString() else index = literal.appendUtf8CodePoint(text, index - 1)

      else -> index = literal.appendUtf8CodePoint(text, index - 1)
    }
  }

  return literal.toString()
}

private fun StringBuilder.appendUtf8CodePoint(text: String, offset: Int): Int {
  val codePoint = Character.codePointAt(text, offset)
  String(Character.toChars(codePoint)).toByteArray(UTF_8).forEach { appendByte(it.toInt() and BYTE_MAX_VALUE) }
  return offset + Character.charCount(codePoint)
}

private fun StringBuilder.appendByte(value: Int) = append((value and BYTE_MAX_VALUE).toChar())

private fun readOctalEscape(text: String, firstDigit: Char, offset: Int): OctalEscape {
  var value = firstDigit - '0'
  var index = offset
  repeat(MAX_OCTAL_ESCAPE_LENGTH - 1) {
    if (index < text.length && text[index] in '0'..'7') {
      value = (value shl OCTAL_SHIFT) or (text[index] - '0')
      index++
    }
  }
  return OctalEscape(value, index)
}

private data class OctalEscape(val value: Int, val endOffset: Int)
