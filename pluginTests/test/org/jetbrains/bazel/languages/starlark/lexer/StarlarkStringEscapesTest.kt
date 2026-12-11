package org.jetbrains.bazel.languages.starlark.lexer

import com.intellij.openapi.util.TextRange
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class StarlarkStringEscapesTest {
  @Test
  fun `should decode the escapes that bazel accepts`() {
    """\a\b\f\n\r\t\v\\\'\"""".values() shouldBe "\u0007\b\u000C\n\r\t\u000B\\'\""
    """\0\7\77\101\377""".values() shouldBe "\u0000\u0007\u003FA\u00FF"
    """\1234""".parts() shouldBe listOf("""\123""" to "escape", "4" to "text")
  }

  @Test
  fun `should report escapes that Bazel rejects`() {
    """a\d\x41\u0042\U00000043\N{X}""".parts() shouldBe listOf(
      "a" to "text",
      """\d""" to "UNKNOWN_ESCAPE",
      """\x""" to "UNKNOWN_ESCAPE",
      "41" to "text",
      """\u""" to "UNKNOWN_ESCAPE",
      "0042" to "text",
      """\U""" to "UNKNOWN_ESCAPE",
      "00000043" to "text",
      """\N""" to "UNKNOWN_ESCAPE",
      "{X}" to "text",
    )
    """\400\777""".parts() shouldBe listOf("""\400""" to "OCTAL_OUT_OF_RANGE", """\777""" to "OCTAL_OUT_OF_RANGE")
    scan("""\400""").single() shouldBe StarlarkStringPart.InvalidEscape(TextRange(0, 4), StarlarkEscapeProblem.OCTAL_OUT_OF_RANGE, '\u0000')
  }

  @Test
  fun `should keep surrogate pair in one invalid escape`() {
    "\\\uD83D\uDE00".parts() shouldBe listOf("\\\uD83D\uDE00" to "UNKNOWN_ESCAPE")
  }

  @Test
  fun `should read line continuations`() {
    "a\\\nb\\\r\nc".parts() shouldBe listOf(
      "a" to "text",
      "\\\n" to "line continuation",
      "b" to "text",
      "\\\r\n" to "line continuation",
      "c" to "text",
    )
  }

  @Test
  fun `should not read escapes in raw strings`() {
    """\d\n\"\400""".parts(isRaw = true) shouldBe listOf("""\d\n\"\400""" to "text")
  }

  @Test
  fun `should read backslash at the end as text`() {
    """ab\""".parts() shouldBe listOf("""ab\""" to "text")
    "".parts() shouldBe emptyList()
  }

  @Test
  fun `should scan only given range`() {
    StarlarkStringPart.fromText(""""a\n"""", TextRange(1, 4), isRaw = false).map { it.range } shouldBe
      listOf(TextRange(1, 2), TextRange(2, 4))
  }

  private fun scan(contents: String, isRaw: Boolean = false): List<StarlarkStringPart> =
    StarlarkStringPart.fromText(contents, TextRange(0, contents.length), isRaw)

  private fun String.parts(isRaw: Boolean = false): List<Pair<String, String>> =
    scan(this, isRaw).map { part ->
      val kind = when (part) {
        is StarlarkStringPart.Text -> "text"
        is StarlarkStringPart.Escape -> "escape"
        is StarlarkStringPart.LineContinuation -> "line continuation"
        is StarlarkStringPart.InvalidEscape -> part.problem.name
      }
      part.range.substring(this) to kind
    }

  private fun String.values(): String =
    scan(this).joinToString("") { part ->
      when (part) {
        is StarlarkStringPart.Escape -> part.value.toString()
        is StarlarkStringPart.Text, is StarlarkStringPart.LineContinuation, is StarlarkStringPart.InvalidEscape ->
          error("Unexpected part: $part")
      }
    }
}
