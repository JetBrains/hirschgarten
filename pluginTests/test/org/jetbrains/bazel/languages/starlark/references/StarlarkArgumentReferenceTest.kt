package org.jetbrains.bazel.languages.starlark.references

import com.intellij.openapi.application.runReadActionBlocking
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkExpressionStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFunctionDeclaration
import org.jetbrains.bazel.languages.starlark.psi.ext.keywordArguments
import org.jetbrains.bazel.languages.starlark.psi.ext.parameters
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.junit.jupiter.api.Test

@BazelTestApplication
class StarlarkArgumentReferenceTest {
  private val myFixture by bazelCodeInsightFixture(testDataDir = "starlark/references")

  @Test
  fun `should resolve arguments in function call`() {
    // given
    myFixture.configureByFile("ArgumentReference.bzl")
    // when
    val expectedResolved = runReadActionBlocking { getParameters() }
    val resolved = runReadActionBlocking { getKeywordArguments()?.map { it.reference?.resolve() } }
    // then
    resolved shouldContainExactlyInAnyOrder expectedResolved
  }

  @Test
  fun `should resolve arguments as kwargs in function call`() {
    // given
    myFixture.configureByFile("KeywordVariadicArgumentReference.bzl")
    // when
    val expectedResolved = runReadActionBlocking { getParameters() }
    val resolved = runReadActionBlocking { getKeywordArguments()?.map { it.reference?.resolve() } }
    // then
    resolved shouldContainExactlyInAnyOrder expectedResolved
  }

  private fun getParameters() =
    myFixture.file.children
      .filterIsInstance<StarlarkFunctionDeclaration>()
      .firstOrNull()
      ?.parameters

  private fun getKeywordArguments() =
    myFixture.file.children
      .filterIsInstance<StarlarkExpressionStatement>()
      .firstOrNull()
      ?.let { it.expression as? StarlarkCallExpression }
      ?.keywordArguments
}
