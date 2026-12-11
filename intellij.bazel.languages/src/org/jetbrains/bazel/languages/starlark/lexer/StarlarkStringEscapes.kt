package org.jetbrains.bazel.languages.starlark.lexer

import com.intellij.openapi.util.TextRange
import org.jetbrains.annotations.ApiStatus

/**
 * https://github.com/bazelbuild/bazel/blob/master/src/main/java/net/starlark/java/syntax/Lexer.java
 */
@ApiStatus.Internal
sealed interface StarlarkStringPart {
  val range: TextRange

  // normal text
  data class Text(override val range: TextRange) : StarlarkStringPart

  // string escapes, e.g., "\n"
  data class Escape(override val range: TextRange, val value: Char) : StarlarkStringPart

  // backslash before multiline string break, it suppresses new line in string value
  data class LineContinuation(override val range: TextRange) : StarlarkStringPart

  data class InvalidEscape(
    override val range: TextRange,
    val problem: StarlarkEscapeProblem,
    val value: Char?,
  ) : StarlarkStringPart

  companion object {
    fun fromText(text: CharSequence, range: TextRange, isRaw: Boolean): List<StarlarkStringPart> =
      scanStarlarkStringContents(text, range, isRaw)
  }
}

@get:ApiStatus.Internal
val StarlarkStringPart.isEscapeSequence: Boolean
  get() = this !is StarlarkStringPart.Text

@ApiStatus.Internal
enum class StarlarkEscapeProblem {
  UNKNOWN_ESCAPE,
  OCTAL_OUT_OF_RANGE,
}

private const val MAX_OCTAL_DIGITS = 3
private const val BYTE_MAX_VALUE = 0xff

@ApiStatus.Internal
fun scanStarlarkStringContents(text: CharSequence, range: TextRange, isRaw: Boolean): List<StarlarkStringPart> {
  val parts = mutableListOf<StarlarkStringPart>()
  val end = range.endOffset
  var textStart = range.startOffset
  var index = range.startOffset

  while (index < end) {
    if (isRaw || text[index] != '\\' || index + 1 >= end) {
      index++
      continue
    }
    if (index > textStart) {
      parts += StarlarkStringPart.Text(TextRange(textStart, index))
    }
    val escapeEnd = escapeEnd(text, index, end)
    parts += escapePart(text, TextRange(index, escapeEnd))
    index = escapeEnd
    textStart = escapeEnd
  }
  if (end > textStart) {
    parts += StarlarkStringPart.Text(TextRange(textStart, end))
  }
  return parts
}

private fun escapeEnd(text: CharSequence, backslash: Int, end: Int): Int {
  val next = text[backslash + 1]
  var escapeEnd = backslash + 2
  when {
    next == '\r' -> {
      if (escapeEnd < end && text[escapeEnd] == '\n') {
        escapeEnd++
      }
    }

    next in '0'..'7' -> {
      while (escapeEnd < end && escapeEnd < backslash + 1 + MAX_OCTAL_DIGITS && text[escapeEnd] in '0'..'7') {
        escapeEnd++
      }
    }

    next.isHighSurrogate() -> {
      if (escapeEnd < end && text[escapeEnd].isLowSurrogate()) {
        escapeEnd++
      }
    }
  }
  return escapeEnd
}

private fun escapePart(text: CharSequence, range: TextRange): StarlarkStringPart {
  fun escape(value: Char) = StarlarkStringPart.Escape(range, value)

  return when (val next = text[range.startOffset + 1]) {
    '\n', '\r' -> StarlarkStringPart.LineContinuation(range)
    'a' -> escape('\u0007')
    'b' -> escape('\b')
    'f' -> escape('\u000C')
    'n' -> escape('\n')
    'r' -> escape('\r')
    't' -> escape('\t')
    'v' -> escape('\u000B')
    '\\', '\'', '"' -> escape(next)
    in '0'..'7' -> {
      val value = text.subSequence(range.startOffset + 1, range.endOffset).toString().toInt(radix = 8)
      if (value > BYTE_MAX_VALUE) {
        StarlarkStringPart.InvalidEscape(range, StarlarkEscapeProblem.OCTAL_OUT_OF_RANGE, (value and BYTE_MAX_VALUE).toChar())
      }
      else {
        escape(value.toChar())
      }
    }

    else -> StarlarkStringPart.InvalidEscape(range, StarlarkEscapeProblem.UNKNOWN_ESCAPE, null)
  }
}
