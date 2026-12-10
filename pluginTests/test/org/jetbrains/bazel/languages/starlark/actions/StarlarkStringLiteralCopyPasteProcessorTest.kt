package org.jetbrains.bazel.languages.starlark.actions

import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.testFramework.runInEdtAndGet
import com.intellij.testFramework.runInEdtAndWait
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.junit.jupiter.api.Test
import java.awt.datatransfer.StringSelection

@BazelTestApplication
class StarlarkStringLiteralCopyPasteProcessorTest {
  private val myFixture by bazelCodeInsightFixture()

  @Test
  fun `should escape text pasted into a string literal`() {
    pasteExternal("""x = "<caret>"""", "a\"b\\c\nd")
    textWithCaret() shouldBe """x = "a\"b\\c\nd<caret>""""
  }

  @Test
  fun `should escape only quote of literal`() {
    pasteExternal("""x = '<caret>'""", "a\"b'c")
    textWithCaret() shouldBe """x = 'a"b\'c<caret>'"""
  }

  @Test
  fun `should keep line breaks in triple quoted literal`() {
    pasteExternal("x = '''<caret>'''", "a\\b\nc")
    textWithCaret() shouldStartWith "x = '''a\\\\b\n"
  }

  @Test
  fun `should not escape text pasted into raw literal`() {
    pasteExternal("""x = r"<caret>"""", """\d+""")
    textWithCaret() shouldBe """x = r"\d+<caret>""""
  }

  @Test
  fun `should not escape text pasted outside literal`() {
    pasteExternal("""x = <caret>""", """"\d"""")
    textWithCaret() shouldBe """x = "\d"<caret>"""
  }

  @Test
  fun `should decode text copied from literal`() {
    myFixture.configureByText("BUILD", "x = \"<selection>a\\tb\\101\\d</selection>\"\ny = ")
    myFixture.performEditorAction(IdeActions.ACTION_EDITOR_COPY)
    pasteAtEnd()
    textWithCaret() shouldBe "x = \"a\\tb\\101\\d\"\ny = a\tbA\\d<caret>"
  }

  @Test
  fun `should keep value when the user copies from one literal to another`() {
    myFixture.configureByText("BUILD", "x = \"<selection>a\\\"b\\\\c</selection>\"\ny = ''")
    myFixture.performEditorAction(IdeActions.ACTION_EDITOR_COPY)
    moveCaretToEnd(shift = -1)
    myFixture.performEditorAction(IdeActions.ACTION_EDITOR_PASTE)
    textWithCaret() shouldBe "x = \"a\\\"b\\\\c\"\ny = 'a\"b\\\\c<caret>'"
  }

  @Test
  fun `should not decode selection that cuts an escape`() {
    myFixture.configureByText("BUILD", "x = \"a<selection>\\</selection>tb\"\ny = ")
    myFixture.performEditorAction(IdeActions.ACTION_EDITOR_COPY)
    pasteAtEnd()
    textWithCaret() shouldBe "x = \"a\\tb\"\ny = \\<caret>"
  }

  private fun pasteExternal(text: String, clipboard: String) {
    myFixture.configureByText("BUILD", text)
    CopyPasteManager.getInstance().setContents(StringSelection(clipboard))
    myFixture.performEditorAction(IdeActions.ACTION_EDITOR_PASTE)
  }

  private fun pasteAtEnd() {
    moveCaretToEnd()
    myFixture.performEditorAction(IdeActions.ACTION_EDITOR_PASTE)
  }

  private fun moveCaretToEnd(shift: Int = 0) {
    runInEdtAndWait {
      myFixture.editor.selectionModel.removeSelection()
      myFixture.editor.caretModel.moveToOffset(myFixture.editor.document.textLength + shift)
    }
  }

  private fun textWithCaret(): String =
    runInEdtAndGet {
      val editor = myFixture.editor
      val offset = editor.caretModel.offset
      editor.document.text.let { it.substring(0, offset) + "<caret>" + it.substring(offset) }
    }
}
