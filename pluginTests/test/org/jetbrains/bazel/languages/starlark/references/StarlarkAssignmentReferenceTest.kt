package org.jetbrains.bazel.languages.starlark.references

import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.psi.PsiElement
import com.intellij.psi.util.childrenOfType
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.languages.starlark.psi.StarlarkAssignmentStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkExpressionStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkParenthesizedExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTupleExpression
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.junit.jupiter.api.Test

@BazelTestApplication
class StarlarkAssignmentReferenceTest {
  private val myFixture by bazelCodeInsightFixture(testDataDir = "starlark/references")

  @Test
  fun `should resolve basic assignment`() {
    // given
    myFixture.configureByFile("AssignmentReference.bzl")
    val expectedResolved = runReadActionBlocking {
      assignment().leftHandSide
    }
    // when
    val resolved = resolveUsage()
    // then
    resolved shouldBe expectedResolved
  }

  @Test
  fun `should resolve tuple assignment`() {
    // given
    myFixture.configureByFile("TupleAssignmentReference.bzl")
    val expectedResolved = runReadActionBlocking {
      (assignment().leftHandSide as StarlarkTupleExpression).elements.first()
    }
    // when
    val resolved = resolveUsage()
    // then
    resolved shouldBe expectedResolved
  }

  @Test
  fun `should resolve parenthesized tuple assignment`() {
    // given
    myFixture.configureByFile("ParenthesizedTupleAssignmentReference.bzl")
    val expectedResolved = runReadActionBlocking {
      ((assignment().leftHandSide as StarlarkParenthesizedExpression).expression as StarlarkTupleExpression).elements.first()
    }
    // when
    val resolved = resolveUsage()
    // then
    resolved shouldBe expectedResolved
  }

  private fun assignment(): StarlarkAssignmentStatement = myFixture.file.childrenOfType<StarlarkAssignmentStatement>().first()

  private fun resolveUsage(): PsiElement? =
    runReadActionBlocking {
      (myFixture.file.childrenOfType<StarlarkExpressionStatement>().firstOrNull()?.expression as? StarlarkReferenceExpression)
        ?.reference
        ?.resolve()
    }
}
