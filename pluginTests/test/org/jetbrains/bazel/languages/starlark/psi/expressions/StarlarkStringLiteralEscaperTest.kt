package org.jetbrains.bazel.languages.starlark.psi.expressions

import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.util.Computable
import com.intellij.psi.ElementManipulators
import com.intellij.psi.util.descendantsOfType
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.languages.starlark.elements.StarlarkQuote
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.isRaw
import org.jetbrains.bazel.languages.starlark.psi.ext.quote
import org.jetbrains.bazel.languages.starlark.psi.ext.stringContents
import org.jetbrains.bazel.languages.starlark.psi.ext.stringContentsOffset
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.junit.jupiter.api.Test

/**
 * Starlark literals are written as Kotlin raw strings, which have no escape sequences of their own, so that they read
 * exactly as they would in a BUILD file. Since `"""` cannot appear in a Kotlin raw string, Starlark triple-quoted
 * strings use `'''`.
 */
@BazelTestApplication
class StarlarkStringLiteralEscaperTest {
  private val myFixture by bazelCodeInsightFixture(testDataDir = "starlark/psi")

  @Test
  fun `should compute contents of differently quoted strings`() {
    readStringLiteral(""""abc"""") { stringContents } shouldBe "abc"
    readStringLiteral("""'abc'""") { stringContents } shouldBe "abc"
    readStringLiteral("\"\"\"abc\"\"\"") { stringContents } shouldBe "abc"
    readStringLiteral("""'''abc'''""") { stringContents } shouldBe "abc"
    readStringLiteral("'''\nabc\n'''") { stringContents } shouldBe "\nabc\n"
    readStringLiteral("""''""") { stringContents } shouldBe ""
    readStringLiteral("""''''''""") { stringContents } shouldBe ""
    readStringLiteral("""r"a\b"""") { stringContents } shouldBe """a\b"""
    readStringLiteral("""b'abc'""") { stringContents } shouldBe "abc"
    readStringLiteral("""rb'abc'""") { stringContents } shouldBe "abc"
    readStringLiteral("""'''abc'''""") { stringContents } shouldBe "abc"
  }

  @Test
  fun `should detect quotes and raw strings`() {
    readStringLiteral(""""abc"""") { quote } shouldBe StarlarkQuote.DOUBLE
    readStringLiteral("""'abc'""") { quote } shouldBe StarlarkQuote.SINGLE
    readStringLiteral("\"\"\"abc\"\"\"") { quote } shouldBe StarlarkQuote.TRIPLE_DOUBLE
    readStringLiteral("""'''abc'''""") { quote } shouldBe StarlarkQuote.TRIPLE_SINGLE
    readStringLiteral("""r"abc"""") { quote } shouldBe StarlarkQuote.DOUBLE
    readStringLiteral("""r'''abc'''""") { quote } shouldBe StarlarkQuote.TRIPLE_SINGLE
    readStringLiteral(""""abc"""") { isRaw } shouldBe false
    readStringLiteral("""r"abc"""") { isRaw } shouldBe true
    readStringLiteral("""rb"abc"""") { isRaw } shouldBe true
    readStringLiteral("""b"abc"""") { isRaw } shouldBe false
  }

  @Test
  fun `should decode escape sequences`() {
    decode(""""a\nb"""") shouldBe "a\nb"
    decode(""""a\tb\\c\"d\'e"""") shouldBe "a\tb\\c\"d'e"
    decode(""""\x41\101\u0042\U00000043"""") shouldBe "AABC"
    decode(""""\U0001F600"""") shouldBe "\uD83D\uDE00"
    decode(""""\0\7a"""") shouldBe "\u0000\u0007a"
    decode(""""\d\xZZ"""") shouldBe """\d\xZZ"""
  }

  @Test
  fun `should not decode raw strings`() {
    decode("""r"a\nb\\c"""") shouldBe """a\nb\\c"""
  }

  @Test
  fun `should drop line continuations in triple quoted strings`() {
    decode(
      """
      '''echo a && \
        echo b'''
      """.trimIndent(),
    ) shouldBe "echo a &&   echo b"
  }

  @Test
  fun `should map decoded offsets back to the host`() {
    readStringLiteral(""""a\nb\x41c"""") {
      val escaper = createLiteralTextEscaper()
      val range = stringContentsOffset
      val decoded = StringBuilder()
      escaper.decode(range, decoded) shouldBe true
      decoded.toString() shouldBe "a\nbAc"
      // decoded: a | \n | b | A | c
      // source:  a | \n | b | \x41 | c   (offset by the opening quote)
      listOf(0, 1, 2, 3, 4, 5).map { escaper.getOffsetInHost(it, range) } shouldBe listOf(1, 2, 4, 5, 9, 10)
      escaper.getOffsetInHost(6, range) shouldBe -1
      escaper.isOneLine() shouldBe true
    }
    readStringLiteral("""'''a'''""") { createLiteralTextEscaper().isOneLine() } shouldBe false
  }

  @Test
  fun `should escape new content`() {
    replaceContents(""""abc"""", "a\"b\\c\nd") shouldBe """"a\"b\\c\nd""""
    replaceContents("""'abc'""", "a'b\"c") shouldBe """'a\'b"c'"""
    replaceContents("""'''abc'''""", "a'b\nc") shouldBe "'''a'b\nc'''"
    replaceContents("""'''abc'''""", "a''b") shouldBe """'''a''b'''"""
    replaceContents("""'''abc'''""", "a'''b") shouldBe """'''a\'''b'''"""
    replaceContents("""'''abc'''""", "ab'") shouldBe """'''ab\''''"""
  }

  @Test
  fun `should keep raw strings raw if possible and convert them to regular strings otherwise`() {
    replaceContents("""r"abc"""", """a\nb""") shouldBe """r"a\nb""""
    replaceContents("""r"a\b"""", """a\b\c""") shouldBe """r"a\b\c""""
    replaceContents("""r"a\b"""", """a\"b""") shouldBe """r"a\"b""""
    replaceContents("""r'''a\b'''""", """a'b''\c""") shouldBe """r'''a'b''\c'''"""
    replaceContents("""r"a\b"""", """a"b""") shouldBe """"a\"b""""
    replaceContents("""r"a\b"""", """a\b"c""") shouldBe """"a\\b\"c""""
    replaceContents("""r'''a\b'''""", "a'''b") shouldBe """'''a\'''b'''"""
    replaceContents("""r'''a\b'''""", "ab'") shouldBe """'''ab\''''"""
    replaceContents("""r"ab"""", """ab\""") shouldBe """"ab\\""""
    replaceContents("""r"ab"""", "a\nb") shouldBe """"a\nb""""
    replaceContents("""rb"ab"""", """a"b""") shouldBe """b"a\"b""""
  }

  private fun decode(literal: String): String =
    readStringLiteral(literal) {
      val decoded = StringBuilder()
      createLiteralTextEscaper().decode(stringContentsOffset, decoded) shouldBe true
      decoded.toString()
    }

  private fun replaceContents(literal: String, newContent: String): String {
    val stringLiteral = stringLiteral(literal)
    return WriteCommandAction.runWriteCommandAction(
      myFixture.project,
      Computable { ElementManipulators.handleContentChange(stringLiteral, newContent).text },
    )
  }

  /** Configures a BUILD file with [literal] and runs [read] on its string literal in a read action. */
  private fun <T> readStringLiteral(literal: String, read: StarlarkStringLiteralExpression.() -> T): T {
    val stringLiteral = stringLiteral(literal)
    return runReadActionBlocking { stringLiteral.read() }
  }

  private fun stringLiteral(literal: String): StarlarkStringLiteralExpression {
    myFixture.configureByText("BUILD", "x = $literal\n")
    return runReadActionBlocking {
      val stringLiteral = myFixture.file.descendantsOfType<StarlarkStringLiteralExpression>().firstOrNull()
      checkNotNull(stringLiteral) { "No string literal found in $literal" }
      stringLiteral.text shouldBe literal
      stringLiteral
    }
  }
}
