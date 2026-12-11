package org.jetbrains.bazel.languages.starlark.indentation

import io.kotest.matchers.string.shouldNotContain
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.runInEdtAndGet
import com.intellij.testFramework.runInEdtAndWait
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.junit.jupiter.api.Test

@BazelTestApplication
class StarlarkStringSplitEnterTest {
  private val myFixture by bazelCodeInsightFixture()

  @Test
  fun `should split literal inside parens`() {
    pressEnter("""foo("ab<caret>cd")""")
    splitResult() shouldBe "foo(\"ab\" +\n    \"<caret>cd\")"
  }

  @Test
  fun `should split literal inside a list`() {
    pressEnter("""x = ['ab<caret>cd']""")
    splitResult() shouldBe "x = ['ab' +\n     '<caret>cd']"
  }

  @Test
  fun `should keep the prefix`() {
    pressEnter("""foo(rb"ab<caret>cd")""")
    splitResult() shouldBe "foo(rb\"ab\" +\n    rb\"<caret>cd\")"
  }

  @Test
  fun `should split after escape sequence`() {
    pressEnter("""foo("ab\<caret>tcd")""")
    splitResult() shouldBe "foo(\"ab\\t\" +\n    \"<caret>cd\")"
  }

  @Test
  fun `should split literal in rule call`() {
    pressEnter("java_library(\n    name = \"ab<caret>cd\",\n)")
    splitResult() shouldBe "java_library(\n    name = \"ab\" +\n           \"<caret>cd\",\n)"
  }

  @Test
  fun `should wrap literal outside brackets in parens`() {
    pressEnter("""x = "ab<caret>cd"""")
    splitResult() shouldBe "x = (\"ab\" +\n     \"<caret>cd\")"
  }

  @Test
  fun `should wrap literal in function body in parens`() {
    pressEnter("def f(a):\n    return 'ab<caret>cd' + a")
    splitResult() shouldBe "def f(a):\n    return ('ab' +\n            '<caret>cd') + a"
  }

  @Test
  fun `should split at the edges of the contents`() {
    pressEnter("""foo("<caret>abcd")""")
    splitResult() shouldBe "foo(\"\" +\n    \"<caret>abcd\")"
    pressEnter("""foo("abcd<caret>")""")
    splitResult() shouldBe "foo(\"abcd\" +\n    \"<caret>\")"
  }

  @Test
  fun `should keep the operands of stronger operator together`() {
    pressEnter("""foo("a%<caret>sb" % x)""")
    splitResult() shouldBe "foo((\"a%\" +\n     \"<caret>sb\") % x)"
    pressEnter("""x = ["a{}<caret>b".format(y)]""")
    splitResult() shouldBe "x = [(\"a{}\" +\n      \"<caret>b\").format(y)]"
  }

  @Test
  fun `should not split a raw literal after an odd count of backslashes`() {
    pressEnter("""x = r"dir\<caret>file"""")
    splitResult() shouldBe "x = (r\"dir\" +\n     r\"<caret>\\file\")"
    pressEnter("""x = r"dir\\<caret>file"""")
    splitResult() shouldBe "x = (r\"dir\\\\\" +\n     r\"<caret>file\")"
  }

  @Test
  fun `should continue a load literal on the next line`() {
    pressEnter("""load(":ru<caret>les.bzl", "rule")""")
    splitResult() shouldBe "load(\":ru\\\n<caret>les.bzl\", \"rule\")"
    pressEnter("""load(":rules.bzl", alias = "ru<caret>le")""")
    splitResult() shouldBe "load(\":rules.bzl\", alias = \"ru\\\n<caret>le\")"
  }

  @Test
  fun `should escape a raw load literal when it continues on the next line`() {
    pressEnter("""load(r":a\b<caret>c.bzl", "rule")""")
    splitResult() shouldBe "load(\":a\\\\b\\\n<caret>c.bzl\", \"rule\")"
  }

  @Test
  fun `should continue a docstring on the next line`() {
    pressEnter("def f():\n    \"Return <caret>one.\"\n    return 1\n", fileName = "defs.bzl")
    splitResult() shouldBe "def f():\n    \"Return \\\n<caret>one.\"\n    return 1\n"
    pressEnter("\"Module <caret>doc.\"\nx = 1\n", fileName = "defs.bzl")
    splitResult() shouldBe "\"Module \\\n<caret>doc.\"\nx = 1\n"
  }

  @Test
  fun `should not split a triple quoted literal`() {
    pressEnter("foo('''ab<caret>cd''')")
    myFixture.editor.document.text shouldNotContain "ab'''"
  }

  @Test
  fun `should not split an unterminated literal`() {
    pressEnter("foo(\"ab<caret>cd")
    myFixture.editor.document.text shouldNotContain "\"ab\""
  }

  private fun pressEnter(text: String, fileName: String = "BUILD") {
    myFixture.configureByText(fileName, text)
    myFixture.type("\n")
  }

  private fun textWithCaret(): String =
    runInEdtAndGet {
      val editor = myFixture.editor
      val offset = editor.caretModel.offset
      editor.document.text.let { it.substring(0, offset) + "<caret>" + it.substring(offset) }
    }

  private fun splitResult(): String {
    runInEdtAndWait {
      PsiDocumentManager.getInstance(myFixture.project).commitAllDocuments()
      PsiTreeUtil.hasErrorElements(myFixture.file) shouldBe false
    }
    return textWithCaret()
  }
}
