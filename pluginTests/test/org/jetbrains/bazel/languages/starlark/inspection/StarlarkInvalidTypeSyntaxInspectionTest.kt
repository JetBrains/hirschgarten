package org.jetbrains.bazel.languages.starlark.inspection

import org.jetbrains.bazel.commons.BazelRelease
import org.jetbrains.bazel.commons.StarlarkTypeSemantics
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.jetbrains.bazel.test.framework.testBazel
import org.jetbrains.bazel.test.framework.testproject.sync
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@BazelTestApplication
class StarlarkInvalidTypeSyntaxInspectionTest {
  private val myFixture by bazelCodeInsightFixture(testDataDir = "starlark/inspection", release = BazelRelease(9))

  private val descriptionIsInstance = StarlarkBundle.message("inspection.description.isinstance.not.supported")
  private val descriptionCastArguments = StarlarkBundle.message("inspection.description.type.check.function.arguments", "cast", "type", "value")
  private val descriptionIsInstanceArguments =
    StarlarkBundle.message("inspection.description.type.check.function.arguments", "isinstance", "value", "type")
  private val descriptionEllipsis = StarlarkBundle.message("inspection.description.ellipsis.expression.not.in.type")
  private val descriptionAugAssignment = StarlarkBundle.message("inspection.description.aug.assignment.statement.must.not.have.type.annotation")
  private val descriptionQualifiedTarget = StarlarkBundle.message("inspection.description.type.annotation.must.be.single.identifier")

  private fun descriptionAliasNotTopLevel(name: String) = StarlarkBundle.message("inspection.description.type.alias.not.top.level", name)

  private fun descriptionDuplicateTypeParameter(name: String) = StarlarkBundle.message("inspection.description.type.parameter.duplicate", name)

  private fun descriptionNotAtFirstBinding(name: String) = StarlarkBundle.message("inspection.description.type.annotation.not.at.first.binding", name)

  private fun descriptionKeyword(name: String) = StarlarkBundle.message("inspection.description.reserved.type.check.function.name", name)

  @BeforeEach
  fun beforeEach() {
    myFixture.testBazel.sync { release(BazelRelease(9)) }
    myFixture.enableInspections(StarlarkInvalidTypeSyntaxInspection())
  }

  @Test
  fun `top level type alias should not be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      type Names = list[str]
      type Pair[K, V] = tuple[K, V]
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `type alias in function should be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      def f():
        <error descr="${descriptionAliasNotTopLevel("Names")}">type Names = list[str]</error>
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `type alias in if statement should be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      if True:
        <error descr="${descriptionAliasNotTopLevel("Names")}">type Names = list[str]</error>
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `ellipsis outside type should be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      x = <error descr="$descriptionEllipsis">...</error>
      f(<error descr="$descriptionEllipsis">...</error>)
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `ellipsis in types should not be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      type Values = tuple[int, ...]
      x: tuple[int, ...] = (1, 2)

      def f(a: tuple[str, ...]) -> tuple[int, ...]:
        return cast(tuple[int, ...], a)

      def g(a):
        return <error descr="$descriptionIsInstance">isinstance(a, tuple[int, ...])</error>
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `ellipsis in value of cast should be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      x = cast(tuple[int, ...], <error descr="$descriptionEllipsis">...</error>)
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `isinstance should be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      def f(x):
        if <error descr="$descriptionIsInstance">isinstance(x, int)</error>:
          return x
        return 0
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `cast without two positional arguments should be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      def f(x):
        a = cast(int, x)
        b = cast(int, x,)
        c = <error descr="$descriptionCastArguments">cast(int, x, x)</error>
        d = <error descr="$descriptionCastArguments">cast(int)</error>
        e = <error descr="$descriptionCastArguments">cast(int, value = x)</error>
        return <error descr="$descriptionCastArguments">cast(int, *x)</error>
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `cast call without type syntax should not be validated against the cast signature`() {
    myFixture.testBazel.sync { release(BazelRelease(8)) }
    myFixture.enableInspections(StarlarkFunctionCallValidationInspection())
    myFixture.configureByText(
      "test.bzl",
      """
      cast(int, 1, 2)
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `isinstance without two positional arguments should be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      def f(x):
        a = <error descr="$descriptionIsInstance">isinstance(x, int,)</error>
        b = <error descr="$descriptionIsInstanceArguments">isinstance(x, int, int)</error>
        c = <error descr="$descriptionIsInstanceArguments">isinstance(x)</error>
        d = <error descr="$descriptionIsInstanceArguments">isinstance(x, type = int)</error>
        return <error descr="$descriptionIsInstanceArguments">isinstance(*x)</error>
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `duplicate function type parameter should be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      def f[T, U, <error descr="${descriptionDuplicateTypeParameter("T")}">T</error>](a: T, b: U) -> T:
        return a
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `duplicate type alias type parameter should be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      type Pair[K, <error descr="${descriptionDuplicateTypeParameter("K")}">K</error>] = tuple[K, K]
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `all duplicate type parameters after the first one should be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      def f[T, <error descr="${descriptionDuplicateTypeParameter("T")}">T</error>, <error descr="${descriptionDuplicateTypeParameter("T")}">T</error>]():
        pass
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `distinct type parameters should not be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      def f[K, V](d: dict[K, V]) -> list[K]:
        return d.keys()

      def g[K, V](d: dict[K, V]) -> list[V]:
        return d.values()
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `type annotation on augmented assignment should be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      x = 1
      <error descr="$descriptionAugAssignment">x: int += 1</error>
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `augmented assignment without type annotation should not be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      x = 1
      x += 1
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `type declaration of qualified name should be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      a = struct(b = 1)
      <error descr="$descriptionQualifiedTarget">a.b</error>: int
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `annotated assignment of qualified name should be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      a = struct(b = 1)
      <error descr="$descriptionQualifiedTarget">a.b</error>: int = 2
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `type annotation on target that is not a name should be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      a = [1]
      <error descr="$descriptionQualifiedTarget">a, b</error>: int
      <error descr="$descriptionQualifiedTarget">a[0]</error>: int = 2
      <error descr="$descriptionQualifiedTarget">f()</error>: int
      <error descr="$descriptionQualifiedTarget">(a, b)</error>: int
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `type annotation after an earlier binding should be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      x = 1
      <error descr="${descriptionNotAtFirstBinding("x")}">x</error>: int

      y: int
      <error descr="${descriptionNotAtFirstBinding("y")}">y</error>: str = "a"

      def f(param):
        local = 1
        <error descr="${descriptionNotAtFirstBinding("local")}">local</error>: int = 2
        <error descr="${descriptionNotAtFirstBinding("param")}">param</error>: int = 3
        return local + param
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `type annotation after an earlier binding should not be highlighted on Bazel 10 without type checking`() {
    myFixture.testBazel.sync { release(BazelRelease(10)) }
    myFixture.configureByText(
      "test.bzl",
      """
      x = 1
      x: int
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `type annotation after an earlier binding should be highlighted on Bazel 10 with static type checking`() {
    myFixture.testBazel.sync {
      release(BazelRelease(10))
      starlarkTypes(StarlarkTypeSemantics.default(BazelRelease(10)).copy(isStaticTypeCheckingEnabled = true))
    }
    myFixture.configureByText(
      "test.bzl",
      """
      x = 1
      <error descr="${descriptionNotAtFirstBinding("x")}">x</error>: int
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `type annotation after an earlier binding should be highlighted on Bazel 10 with dynamic type checking`() {
    myFixture.testBazel.sync {
      release(BazelRelease(10))
      starlarkTypes(StarlarkTypeSemantics.default(BazelRelease(10)).copy(isDynamicTypeCheckingEnabled = true))
    }
    myFixture.configureByText(
      "test.bzl",
      """
      x = 1
      <error descr="${descriptionNotAtFirstBinding("x")}">x</error>: int
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `type annotation at the first binding should not be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      x: int
      x = 1

      def f():
        x: str = "a"
        return x

      def g():
        x: int = 1
        return x
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `type annotation on parenthesized name should not be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      (x): int = 1
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `annotated binding of single name should not be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      x: int
      y: int = 1

      def f():
        z: str = "a"
        return z
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `assignment of qualified name without type annotation should not be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      a = struct(b = 1)
      a.b = 2
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `cast and isinstance as names should be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      load(":defs.bzl", <error descr="${descriptionKeyword("cast")}">cast</error> = "c")
      def <error descr="${descriptionKeyword("cast")}">cast</error>(<error descr="${descriptionKeyword("isinstance")}">isinstance</error>):
        pass
      <error descr="${descriptionKeyword("isinstance")}">isinstance</error> = 1
      x = y.<error descr="${descriptionKeyword("cast")}">cast</error>
      f(<error descr="${descriptionKeyword("cast")}">cast</error> = 1)
      print(<error descr="${descriptionKeyword("isinstance")}">isinstance</error>)
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `call of cast should not be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      load(":defs.bzl", "cast")
      x = cast(int, 1)
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `BUILD file should not be highlighted`() {
    myFixture.configureByText(
      "BUILD",
      """
      x = ...
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `bzl file of Bazel 8 should not be highlighted`() {
    myFixture.testBazel.sync { release(BazelRelease(8, 4)) }
    myFixture.configureByText(
      "test.bzl",
      """
      x = ...
      """.trimIndent(),
    ).virtualFile
    myFixture.checkHighlighting(true, false, false)
  }
}
