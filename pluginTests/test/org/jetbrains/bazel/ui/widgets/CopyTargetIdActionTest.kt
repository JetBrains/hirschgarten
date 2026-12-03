package org.jetbrains.bazel.ui.widgets

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.testFramework.common.timeoutRunBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@BazelTestApplication
class CopyTargetIdActionTest {
  private val myFixture by bazelCodeInsightFixture()

  @Test
  fun `action is visible on the rule name`() {
    assertTrue(isVisible("BUILD", """cc_lib<caret>rary(name = "a")"""))
  }

  @Test
  fun `action is visible on the name argument`() {
    assertTrue(isVisible("BUILD", """cc_library(name = "<caret>a")"""))
  }

  @Test
  fun `action is hidden on an assigned call`() {
    assertFalse(isVisible("BUILD", """x = cc_lib<caret>rary(name = "a")"""))
  }

  @Test
  fun `action is hidden in a function body`() {
    assertFalse(isVisible("BUILD", "def f():\n    cc_lib<caret>rary(name = \"a\")"))
  }

  @Test
  fun `action is hidden for a name that is not a string`() {
    assertFalse(isVisible("BUILD", "cc_lib<caret>rary(name = VAR)"))
  }

  @Test
  fun `action is hidden in a bzl file`() {
    assertFalse(isVisible("defs.bzl", """cc_lib<caret>rary(name = "a")"""))
  }

  private fun isVisible(fileName: String, text: String): Boolean = timeoutRunBlocking {
    val context = withContext(Dispatchers.EDT) {
      myFixture.configureByText(fileName, text)
      SimpleDataContext.builder()
        .add(CommonDataKeys.PROJECT, myFixture.project)
        .add(CommonDataKeys.PSI_FILE, myFixture.file)
        .add(CommonDataKeys.CARET, myFixture.editor.caretModel.currentCaret)
        .build()
    }
    val action = ActionManager.getInstance().getAction("CopyTargetIdAction")!!
    val event = AnActionEvent.createEvent(context, action.templatePresentation.clone(), ActionPlaces.EDITOR_POPUP, ActionUiKind.POPUP, null)
    readAction { action.update(event) }
    event.presentation.isEnabledAndVisible
  }
}
