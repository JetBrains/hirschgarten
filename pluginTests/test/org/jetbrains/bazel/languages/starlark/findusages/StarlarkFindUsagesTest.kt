package org.jetbrains.bazel.languages.starlark.findusages

import com.intellij.codeInsight.TargetElementUtil
import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiMethod
import com.intellij.psi.util.descendantsOfType
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import com.intellij.usageView.UsageInfo
import com.intellij.usages.impl.rules.UsageType
import com.intellij.usages.impl.rules.UsageTypeProvider
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.languages.starlark.psi.StarlarkNamedElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkParameter
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.isBinding
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.junit.jupiter.api.Test

@BazelTestApplication
class StarlarkFindUsagesTest {
  private val myFixture by bazelCodeInsightFixture()

  // region Functions

  @Test
  fun `should find function call usages`() {
    myFixture.configureByText(
      "defs.bzl",
      """
      def helper(x):
          return x + 1

      helper(1)
      helper(2)
      """.trimIndent(),
    )
    myFixture.findStarlarkUsages("helper") shouldHaveSize 2
  }

  @Test
  fun `should find usage of loaded function in another file`() {
    myFixture.addFileToProject("BUILD", "")
    val defsFile = myFixture.addFileToProject(
      "defs.bzl",
      """
      def helper(x):
          return x + 1
      """.trimIndent(),
    )
    myFixture.addFileToProject(
      "consumer.bzl",
      """
      load("//:defs.bzl", "helper")

      result = helper(42)
      """.trimIndent(),
    )
    myFixture.openFileInEditor(defsFile.virtualFile)
    myFixture.findStarlarkUsages("helper") shouldHaveSize 2
  }

  @Test
  fun `should not find usages for unreferenced function`() {
    myFixture.configureByText(
      "defs.bzl",
      """
      def helper(x):
          return x + 1

      y = 42
      """.trimIndent(),
    )
    myFixture.findStarlarkUsages("helper").shouldBeEmpty()
  }

  // endregion

  // region Variables

  @Test
  fun `should find variable usage in same file`() {
    myFixture.configureByText(
      "defs.bzl",
      """
      x = 42
      y = x + 1
      """.trimIndent(),
    )
    myFixture.findStarlarkUsages("x") shouldHaveSize 1
  }

  @Test
  fun `should find variable usage inside function`() {
    myFixture.configureByText(
      "defs.bzl",
      """
      def foo():
          x = 1
          y = x + x
      """.trimIndent(),
    )
    myFixture.findStarlarkUsages("x") shouldHaveSize 2
  }

  @Test
  fun `should find usage of loaded variable in another file`() {
    myFixture.addFileToProject("BUILD", "")
    val defsFile = myFixture.addFileToProject(
      "defs.bzl",
      """
      MY_CONST = 42
      """.trimIndent(),
    )
    myFixture.addFileToProject(
      "consumer.bzl",
      """
      load("//:defs.bzl", "MY_CONST")

      x = MY_CONST + 1
      """.trimIndent(),
    )
    myFixture.openFileInEditor(defsFile.virtualFile)
    myFixture.findStarlarkUsages("MY_CONST") shouldHaveSize 2
  }

  @Test
  fun `should not find usages for unreferenced variable`() {
    myFixture.configureByText(
      "defs.bzl",
      """
      x = 42
      y = 1
      """.trimIndent(),
    )
    myFixture.findStarlarkUsages("x").shouldBeEmpty()
  }

  // endregion

  // region Types

  @Test
  fun `should not find load of type alias in another file`() {
    myFixture.addFileToProject("BUILD", "")
    val defsFile = myFixture.addFileToProject(
      "defs.bzl",
      """
      type IntList = list[int]
      """.trimIndent(),
    )
    myFixture.addFileToProject(
      "consumer.bzl",
      """
      load("//:defs.bzl", "IntList")

      def f(x: IntList):
          pass
      """.trimIndent(),
    )
    myFixture.openFileInEditor(defsFile.virtualFile)
    myFixture.findStarlarkUsages("IntList").shouldBeEmpty()
  }

  @Test
  fun `should find usage of loaded type declaration in another file`() {
    myFixture.addFileToProject("BUILD", "")
    val defsFile = myFixture.addFileToProject(
      "defs.bzl",
      """
      MY_CONST: int
      """.trimIndent(),
    )
    myFixture.addFileToProject(
      "consumer.bzl",
      """
      load("//:defs.bzl", "MY_CONST")

      x = MY_CONST + 1
      """.trimIndent(),
    )
    myFixture.openFileInEditor(defsFile.virtualFile)
    myFixture.findStarlarkUsages("MY_CONST") shouldHaveSize 2
  }

  // endregion

  // region Parameters

  @Test
  fun `should find parameter usage in function body`() {
    myFixture.configureByText(
      "defs.bzl",
      """
      def foo(x, y):
          return x + y
      """.trimIndent(),
    )
    myFixture.findStarlarkUsages("x") shouldHaveSize 1
  }

  @Test
  fun `should find parameter usage in lambda`() {
    myFixture.configureByText(
      "defs.bzl",
      """
      f = lambda x, y: x + y
      """.trimIndent(),
    )
    myFixture.findStarlarkUsages("x") shouldHaveSize 1
  }

  @Test
  fun `should not find usages for unused parameter`() {
    myFixture.configureByText(
      "defs.bzl",
      """
      def foo(x, y):
          return y
      """.trimIndent(),
    )
    myFixture.findStarlarkUsages("x").shouldBeEmpty()
  }

  // endregion

  // region Scope boundaries

  @Test
  fun `should not find usages of same-named variable in sibling function`() {
    myFixture.configureByText(
      "defs.bzl",
      """
      def foo():
          x = 1
          return x

      def bar():
          x = 2
          return x
      """.trimIndent(),
    )
    myFixture.findStarlarkUsages("x") shouldHaveSize 1
  }

  @Test
  fun `should not find usages of parameter in sibling function`() {
    myFixture.configureByText(
      "defs.bzl",
      """
      def foo(x):
          return x

      def bar(x):
          return x
      """.trimIndent(),
    )
    myFixture.findStarlarkUsages("x") shouldHaveSize 1
  }

  @Test
  fun `should not leak comprehension variable to enclosing scope`() {
    myFixture.configureByText(
      "defs.bzl",
      """
      def foo():
          x = 10
          result = [x for x in range(5)]
          return x
      """.trimIndent(),
    )
    val usages = runReadActionBlocking {
      val compTarget = myFixture.file.descendantsOfType<StarlarkReferenceExpression>()
        .findLast { it.isBinding && it.name == "x" }
        .shouldNotBeNull()
      myFixture.findUsages(compTarget)
    }
    usages shouldHaveSize 1
  }

  @Test
  fun `should not leak lambda parameter to enclosing scope`() {
    myFixture.configureByText(
      "defs.bzl",
      """
      x = 10
      f = lambda x: x + 1
      y = x + 2
      """.trimIndent(),
    )
    val usages = runReadActionBlocking {
      val lambdaParam = myFixture.file.descendantsOfType<StarlarkParameter>()
        .find { it.name == "x" }
        .shouldNotBeNull()
      myFixture.findUsages(lambdaParam)
    }
    usages shouldHaveSize 1
  }

  // endregion

  // region Comprehensions

  @Test
  fun `should find comprehension variable usage`() {
    myFixture.configureByText(
      "defs.bzl",
      """
      result = [x * 2 for x in range(10)]
      """.trimIndent(),
    )
    myFixture.findStarlarkUsages("x") shouldHaveSize 1
  }

  // endregion

  // region Caret position

  @Test
  fun `should find usages of the first binding from a read`() {
    myFixture.findUsagesAtCaret(
      """
      def f():
          x = 1
          x = 2
          return <caret>x
      """.trimIndent(),
    ) shouldBe myFixture.offsetsOf("x = 2", "return x")
  }

  @Test
  fun `should find usages of the first binding from the binding`() {
    myFixture.findUsagesAtCaret(
      """
      def f():
          <caret>x = 1
          x = 2
          return x
      """.trimIndent(),
    ) shouldBe myFixture.offsetsOf("x = 2", "return x")
  }

  @Test
  fun `should find usages of the first binding from a reassignment`() {
    myFixture.findUsagesAtCaret(
      """
      def f():
          x = 1
          <caret>x = 2
          return x
      """.trimIndent(),
    ) shouldBe myFixture.offsetsOf("x = 2", "return x")
  }

  @Test
  fun `an unresolved name is no target element`() {
    myFixture.targetElementAtCaret("print(<caret>undefined_name)").shouldBeNull()
  }

  @Test
  fun `the throwaway name is no target element`() {
    myFixture.targetElementAtCaret("for <caret>_ in []:\n    pass").shouldBeNull()
  }

  // endregion

  // region Unrelated results

  @Test
  fun `should not find usages in non-starlark files`() {
    myFixture.configureByText(
      "defs.bzl",
      """
      def foo():
        a = 1
      """.trimIndent(),
    )
    myFixture.addFileToProject(
      "README.md",
      """
      # Project
      This project uses `foo` function.
      """.trimIndent(),
    )

    myFixture.findStarlarkUsages("foo").shouldBeEmpty()
  }

  // endregion

  // region Usage types

  @Test
  fun `should give starlark usage types to starlark usages`() {
    myFixture.addFileToProject("BUILD", "")
    val defsFile = myFixture.addFileToProject(
      "defs.bzl",
      """
      def helper(x):
          return x + 1
      """.trimIndent(),
    )
    myFixture.addFileToProject(
      "consumer.bzl",
      """
      load("//:defs.bzl", "helper")

      result = helper(42)
      """.trimIndent(),
    )
    myFixture.openFileInEditor(defsFile.virtualFile)
    usageTypes(myFixture.findStarlarkUsages("helper")) shouldContainExactlyInAnyOrder listOf(StarlarkUsageTypes.LOAD, StarlarkUsageTypes.CODE)
  }

  @Test
  fun `should not give starlark usage type to usages in other languages`() {
    val javaFile = myFixture.addFileToProject(
      "com/example/MyClass.java",
      """
      package com.example;
      public class MyClass {
        void foo() {}
        void bar() { foo(); }
      }
      """.trimIndent(),
    )
    val usages = runReadActionBlocking {
      myFixture.findUsages(javaFile.descendantsOfType<PsiMethod>().first { it.name == "foo" })
    }
    usageTypes(usages) shouldBe listOf(UsageType.UNCLASSIFIED)
  }

  // endregion
}

private fun CodeInsightTestFixture.findUsagesAtCaret(text: String): List<Int> {
  configureByText("defs.bzl", text)
  return runReadActionBlocking {
    val target = TargetElementUtil.findTargetElement(editor, TargetElementUtil.getInstance().allAccepted)
      ?: error("No target element at the caret")
    findUsages(target).map { it.element!!.textOffset }.sorted()
  }
}

private fun CodeInsightTestFixture.targetElementAtCaret(text: String): PsiElement? {
  configureByText("defs.bzl", text)
  return runReadActionBlocking {
    TargetElementUtil.findTargetElement(editor, TargetElementUtil.getInstance().allAccepted)
  }
}

private fun CodeInsightTestFixture.offsetsOf(vararg fragments: String): List<Int> =
  runReadActionBlocking {
    fragments.map { fragment -> file.text.indexOf(fragment) + fragment.indexOf("x") }
  }

private fun CodeInsightTestFixture.findStarlarkUsages(name: String) =
  runReadActionBlocking {
    findUsages(
      file.descendantsOfType<StarlarkNamedElement>()
        .find { it.nameIdentifier != null && it.name == name }
        ?: error("Declaration '$name' not found"),
    )
  }

private fun usageTypes(usages: Collection<UsageInfo>): List<UsageType> =
  runReadActionBlocking {
    usages.map { usage ->
      UsageTypeProvider.EP_NAME.extensionList.firstNotNullOfOrNull { it.getUsageType(usage.element!!) } ?: UsageType.UNCLASSIFIED
    }
  }
