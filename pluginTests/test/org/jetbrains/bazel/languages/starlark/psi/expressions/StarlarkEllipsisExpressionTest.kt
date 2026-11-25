package org.jetbrains.bazel.languages.starlark.psi.expressions

import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.psi.util.descendantsOfType
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.types.shouldBeInstanceOf
import org.jetbrains.bazel.languages.starlark.psi.expressions.arguments.StarlarkArgumentExpression
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.junit.jupiter.api.Test

@BazelTestApplication
class StarlarkEllipsisExpressionTest {
  private val myFixture by bazelCodeInsightFixture()

  @Test
  fun `ellipsis should be the value of an argument`() {
    val file = myFixture.configureByText("a.bzl", "f(...)")
    runReadActionBlocking {
      file.descendantsOfType<StarlarkArgumentExpression>().single().getValue().shouldBeInstanceOf<StarlarkEllipsisExpression>()
    }
  }

  @Test
  fun `ellipsis should be an operand of a binary expression`() {
    val file = myFixture.configureByText("a.bzl", "x = ... | None")
    runReadActionBlocking {
      file.descendantsOfType<StarlarkBinaryExpression>().single().getOperands().shouldHaveSize(2)
    }
  }
}
