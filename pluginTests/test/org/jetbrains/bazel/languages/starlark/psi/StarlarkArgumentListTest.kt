package org.jetbrains.bazel.languages.starlark.psi

import com.intellij.openapi.application.EDT
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.testFramework.common.timeoutRunBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.bazel.languages.starlark.psi.ext.addFirstArgument
import org.jetbrains.bazel.languages.starlark.psi.ext.addLastArgument
import org.jetbrains.bazel.languages.starlark.psi.ext.topLevelCalls
import org.jetbrains.bazel.languages.starlark.rename.StarlarkElementGenerator
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@BazelTestApplication
internal class StarlarkArgumentListTest {
  private val myFixture by bazelCodeInsightFixture()

  @Test
  fun `adds the last argument before the closing parenthesis`() {
    assertEquals("foo(x = 1)", withAddedArgument("foo()") { list, argument -> list.addLastArgument(argument) })
  }

  @Test
  fun `adds the last argument at the end of an unclosed call`() {
    assertEquals("foo(x = 1", withAddedArgument("foo(") { list, argument -> list.addLastArgument(argument) })
  }

  @Test
  fun `adds the last argument after the arguments of an unclosed call`() {
    assertEquals("foo(a, b,x = 1\n", withAddedArgument("foo(a, b,\n") { list, argument -> list.addLastArgument(argument) })
  }

  @Test
  fun `adds the first argument after the opening parenthesis`() {
    assertEquals("foo(x = 1", withAddedArgument("foo(") { list, argument -> list.addFirstArgument(argument) })
  }

  private fun withAddedArgument(text: String, add: (StarlarkArgumentList, StarlarkKeywordArgumentExpression) -> Unit): String =
    timeoutRunBlocking {
      withContext(Dispatchers.EDT) {
        val file = myFixture.addFileToProject("BUILD", text) as StarlarkFile
        val list = file.topLevelCalls.single().argumentList
        val argument = StarlarkElementGenerator(myFixture.project).createKeywordArgument("x = 1").psi as StarlarkKeywordArgumentExpression
        WriteCommandAction.runWriteCommandAction(myFixture.project) { add(list, argument) }
        file.text
      }
    }
}
