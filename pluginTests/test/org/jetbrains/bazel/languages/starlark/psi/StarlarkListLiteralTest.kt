package org.jetbrains.bazel.languages.starlark.psi

import com.intellij.openapi.application.runReadActionBlocking
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.junit.jupiter.api.Test

@BazelTestApplication
class StarlarkListLiteralTest {
  private val myFixture by bazelCodeInsightFixture(testDataDir = "starlark/psi")

  @Test
  fun `should get list elements`() {
    // given
    myFixture.configureByFile("ListLiteral.bzl")
    val list = getLists().single()
    val expected = listOf("\"first\"", "\"second\"")
    // when
    val elements = runReadActionBlocking { list.elements.map { it.text } }
    // then
    elements shouldBe expected
  }

  private fun getLists() =
    runReadActionBlocking {
      myFixture.file.children
        .filterIsInstance<StarlarkExpressionStatement>()
        .mapNotNull { it.expression as? StarlarkListLiteralExpression }
    }
}
