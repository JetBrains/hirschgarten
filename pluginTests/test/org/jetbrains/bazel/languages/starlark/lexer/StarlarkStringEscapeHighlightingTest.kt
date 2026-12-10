package org.jetbrains.bazel.languages.starlark.lexer

import com.intellij.psi.StringEscapesTokenTypes
import com.intellij.testFramework.junit5.TestApplication
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.languages.starlark.highlighting.StarlarkSyntaxHighlighter
import org.jetbrains.bazel.languages.starlark.parser.generated.StarlarkTokenTypes
import org.junit.jupiter.api.Test

@TestApplication
class StarlarkStringEscapeHighlightingTest {
  @Test
  fun `should string literals into escapes`() {
    """"a\tb\d"""".tokens() shouldBe listOf(""""a""" to STRING, """\t""" to VALID, "b" to STRING, """\d""" to INVALID, "\"" to STRING)
    """b'\377\400'""".tokens() shouldBe listOf("b'" to BYTES, """\377""" to VALID, """\400""" to INVALID, "'" to BYTES)
    """r"\d\n"""".tokens() shouldBe listOf("""r"\d\n"""" to STRING)
    "'''a\\\nb'''".tokens() shouldBe listOf("'''a" to STRING, "\\\n" to VALID, "b'''" to STRING)
    """"a\n""".tokens() shouldBe listOf(""""a""" to STRING, """\n""" to VALID)
    """x = "\d"""".tokens().filter { it.second != OTHER } shouldBe listOf("\"" to STRING, """\d""" to INVALID, "\"" to STRING)
  }

  private fun String.tokens(): List<Pair<String, String>> {
    val lexer = StarlarkSyntaxHighlighter.highlightingLexer
    lexer.start(this)
    val tokens = mutableListOf<Pair<String, String>>()
    while (lexer.tokenType != null) {
      val name = when (lexer.tokenType) {
        StarlarkTokenTypes.STRING -> STRING
        StarlarkTokenTypes.BYTES -> BYTES
        StringEscapesTokenTypes.VALID_STRING_ESCAPE_TOKEN -> VALID
        StringEscapesTokenTypes.INVALID_CHARACTER_ESCAPE_TOKEN -> INVALID
        else -> OTHER
      }
      tokens += substring(lexer.tokenStart, lexer.tokenEnd) to name
      lexer.advance()
    }
    return tokens
  }

  private companion object {
    const val STRING = "string"
    const val BYTES = "bytes"
    const val VALID = "valid escape"
    const val INVALID = "invalid escape"
    const val OTHER = "other"
  }
}
