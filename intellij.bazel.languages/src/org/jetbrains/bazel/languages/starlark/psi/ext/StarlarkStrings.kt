package org.jetbrains.bazel.languages.starlark.psi.ext

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.impl.source.tree.LeafElement
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.elements.StarlarkQuote
import org.jetbrains.bazel.languages.starlark.lexer.StarlarkStringPart
import org.jetbrains.bazel.languages.starlark.lexer.scanStarlarkStringContents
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
 * The value that Bazel's lexer gives the literal, or null for an unterminated literal:
 * https://github.com/bazelbuild/bazel/blob/master/src/main/java/net/starlark/java/syntax/Lexer.java
 *
 * An invalid escape sequence stays as '\' + the escaped character, because Bazel reports a lexer error but still
 * stores that value in the STRING token.
 */
@get:ApiStatus.Internal
val StarlarkStringLiteralExpression.decodedValue: String?
  get() {
    val text = text
    if (stringContentsOffset.endOffset == text.length) return null
    val literal = StringBuilder()
    for (part in stringParts) {
      when (part) {
        is StarlarkStringPart.Text -> literal.appendUtf8(part.range.subSequence(text))
        is StarlarkStringPart.Escape -> literal.appendByte(part.value.code)
        is StarlarkStringPart.LineContinuation -> Unit
        is StarlarkStringPart.InvalidEscape ->
          part.value?.let { literal.appendByte(it.code) } ?: literal.appendUtf8(part.range.subSequence(text))
      }
    }
    return literal.toString()
  }

/**
 * The value of the literal as Unicode text, or null for a literal that Bazel's lexer cannot read.
 * [decodedValue] holds one char for each UTF-8 byte, as Bazel stores a string, but a file name is Unicode text.
 */
@get:ApiStatus.Internal
val StarlarkStringLiteralExpression.decodedText: String?
  get() = decodedValue?.let { value -> String(ByteArray(value.length) { value[it].code.toByte() }, UTF_8) }

@get:ApiStatus.Internal
val StarlarkStringLiteralExpression.stringParts: List<StarlarkStringPart>
  get() = scanStarlarkStringContents(text, stringContentsOffset, isRaw)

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

private const val BYTE_MAX_VALUE = 0xff

private val StarlarkStringLiteralExpression.rawPrefixLength: Int
  get() {
    val prefix = text.takeWhile { !it.isQuote() }
    return if (prefix in ALLOWED_STRING_PREFIXES) prefix.length else 0
  }

private fun Char.isQuote(): Boolean = this == '\'' || this == '"'

private val ALLOWED_STRING_PREFIXES = setOf("", "r", "b", "rb", "br") // capital letters are not allowed here in Starlark

private fun StringBuilder.appendUtf8(text: CharSequence) {
  text.toString().toByteArray(UTF_8).forEach { appendByte(it.toInt()) }
}

private fun StringBuilder.appendByte(value: Int) = append((value and BYTE_MAX_VALUE).toChar())
