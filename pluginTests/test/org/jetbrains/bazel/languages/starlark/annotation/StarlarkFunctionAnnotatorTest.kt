package org.jetbrains.bazel.languages.starlark.annotation

import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.junit.jupiter.api.Test

@BazelTestApplication
class StarlarkFunctionAnnotatorTest {
  private val myFixture by bazelCodeInsightFixture(testDataDir = "starlark/annotation")

  @Test
  fun testFunctionAnnotator() {
    myFixture.configureByFile("FunctionAnnotatorTestData.bzl")
    myFixture.checkHighlighting(true, true, true)
  }

  @Test
  fun testHighlightingForCustomMacro() {
    myFixture.addFileToProject(
      "def.bzl",
      """
        load("@rules_java//java:defs.bzl", _alias = "java_library")

        def java_library(
                my_custom_param = False,
                 **kwargs):
            #     my awesome logic based on 'my_custom_param' param value
            _alias(**kwargs)        
      """.trimIndent(),
    )
    myFixture.addFileToProject(
      "MODULE.bazel",
      """
        module(name = "null", version = "0.1.0")
        bazel_dep(name = "rules_java", version = "8.10.0")
      """.trimIndent(),
    )
    myFixture.configureByText(
      "BUILD",
      """
        load("//:def.bzl", "java_library")

        <info descr="null" textAttributesKey="STARLARK_FUNCTION_DECLARATION">java_library</info>(
            <info descr="null" textAttributesKey="STARLARK_NAMED_ARGUMENT">name</info> <info descr="null" textAttributesKey="STARLARK_NAMED_ARGUMENT">=</info> "example",
            <info descr="null" textAttributesKey="STARLARK_NAMED_ARGUMENT">my_custom_param</info> <info descr="null" textAttributesKey="STARLARK_NAMED_ARGUMENT">=</info> True,
        )
      """.trimIndent(),
    )

    myFixture.checkHighlighting(false, true, false)
  }

  @Test
  fun `type alias keyword should be highlighted as keyword`() {
    myFixture.configureByText(
      "test.bzl",
      """
      <info descr="null" textAttributesKey="STARLARK_KEYWORD">type</info> IntList = list[int]
      type = 1
      """.trimIndent(),
    )
    myFixture.checkHighlighting(false, true, false)
  }

  @Test
  fun `type parameters should be highlighted in their declaration and in types`() {
    myFixture.configureByText(
      "test.bzl",
      """
      def <info descr="null" textAttributesKey="STARLARK_FUNCTION_DECLARATION">first</info>[<info descr="null" textAttributesKey="STARLARK_TYPE_PARAMETER">T</info>](items: list[<info descr="null" textAttributesKey="STARLARK_TYPE_PARAMETER">T</info>]) -> <info descr="null" textAttributesKey="STARLARK_TYPE_PARAMETER">T</info>:
          T = items[0]
          return T

      <info descr="null" textAttributesKey="STARLARK_KEYWORD">type</info> Pair[<info descr="null" textAttributesKey="STARLARK_TYPE_PARAMETER">K</info>] = tuple[<info descr="null" textAttributesKey="STARLARK_TYPE_PARAMETER">K</info>, int]
      """.trimIndent(),
    )
    myFixture.checkHighlighting(false, true, false)
  }
}
