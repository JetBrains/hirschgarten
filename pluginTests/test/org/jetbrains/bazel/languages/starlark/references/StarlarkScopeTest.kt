package org.jetbrains.bazel.languages.starlark.references

import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.psi.PsiElement
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.commons.BazelRelease
import org.jetbrains.bazel.commons.StarlarkTypeSemantics
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.jetbrains.bazel.test.framework.testBazel
import org.jetbrains.bazel.test.framework.testproject.sync
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@BazelTestApplication
class StarlarkScopeTest {
  private val myFixture by bazelCodeInsightFixture(release = BazelRelease(9, 3))

  @BeforeEach
  fun beforeEach() {
    myFixture.testBazel.sync()
  }

  @Test
  fun `function scope is preferred to top-level scope`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      foo = 1
      def bar():
          <target>foo = 2
          return <caret>foo
      """.trimIndent(),
    )
  }

  @Test
  fun `parameters are preferred to top-level scope`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      foo = 1
      def bar(<target>foo = 2):
          return <caret>foo
      """.trimIndent(),
    )
  }

  @Test
  fun `default values resolve to outer scope`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      <target>foo = 1
      def bar(baz = <caret>foo):
          foo = 2
      """.trimIndent(),
    )
  }

  @Test
  fun `resolve to nested assignments in module block`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      if 1 != 2:
          <target>foo = 2
      else:
          foo = 3
      foo = 4
      <caret>foo
      """.trimIndent(),
    )
  }

  @Test
  fun `resolve to nested assignments in function block`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      foo = 1
      def bar():
          if 1 != 2:
              <target>foo = 2
          else:
              foo = 3
          foo = 4
          return <caret>foo
      """.trimIndent(),
    )
  }

  @Test
  fun `resolve to deeply nested assignments in module block`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      if 1 != 2:
          baz()
          if 3 != 4:
              for i in range(10):
                  <target>foo = 2
          else:
              foo = 3
          foo = 4
      foo = 5
      <caret>foo
      """.trimIndent(),
    )
  }

  @Test
  fun `resolve to deeply nested assignments in function block`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      foo = 1
      def bar():
          if 1 != 2:
              baz()
              if 3 != 4:
                  for i in range(10):
                      <target>foo = 2
              else:
                  foo = 3
              foo = 4
          foo = 5
          return <caret>foo
      """.trimIndent(),
    )
  }

  @Test
  fun `resolve to later binding in same block`() {
    // Taken from:
    // https://github.com/bazelbuild/starlark/blob/6dd78ee3a66820a8b7571239946466cc702b209e/spec.md#name-binding-and-variables
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      y = "goodbye"

      def hello():
          for x in (1, 2):
              if x == 2:
                  print(<caret>y) # prints "hello"
              if x == 1:
                  <target>y = "hello"
      """.trimIndent(),
    )
  }

  @Test
  fun `resolve to conditionally assigned variable`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      if 1:
          bar = 1
      elif 2:
          <target>baz = 1
      else 3:
          quz = 1
      <caret>baz
      """.trimIndent(),
    )
  }

  @Test
  fun `falls back to higher scope`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def <target>foo():
          def bar():
              def baz():
                  print(<caret>foo)
      """.trimIndent(),
    )
  }

  @Test
  fun `falls back to load`() {
    // given
    myFixture.addFileToProject("BUILD", "")
    val defsFile =
      myFixture.addFileToProject(
        "defs.bzl",
        """
        if 0:
            qux = 1
        else:
            quz = 2
        """.trimIndent(),
      )

    myFixture.configureByText(
      "test.bzl",
      """
      load("//:defs.bzl", "quz")

      def foo():
          def bar():
              def baz():
                  print(<caret>quz)
      """.trimIndent(),
    )

    // when
    val resolved = runReadActionBlocking {
      val reference = myFixture.file.findReferenceAt(myFixture.caretOffset)
      reference!!.resolve()
    }

    // then
    resolved.shouldNotBeNull()
    runReadActionBlocking { resolved.containingFile } shouldBe defsFile
    runReadActionBlocking { resolved.line } shouldBe 3
    runReadActionBlocking { resolved.column } shouldBe 4
  }

  @Test
  fun `not found`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def foo():
          def bar():
              def baz():
                  print(<caret>quz)
      """.trimIndent(),
    )
  }

  @Test
  fun `does not search in inner scope`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def foo():
          bar = 1
      <caret>bar
      """.trimIndent(),
    )
  }

  @Test
  fun `does not search in parameters of inner scope`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def foo(bar = 1):
          pass
      <caret>bar
      """.trimIndent(),
    )
  }

  @Test
  fun `does consider expressions before dot`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      <target>baz = struct(bar = 500)
      <caret>baz.bar
      """.trimIndent(),
    )
  }

  @Test
  fun `does not consider expressions after dot`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      bar = 500
      baz.<caret>bar
      """.trimIndent(),
    )
  }

  @Test
  fun `does consider reference into struct`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      baz = struct(foo = 42, <target>bar = 4711)
      baz.<caret>bar
      """.trimIndent(),
    )
  }

  @Test
  fun `does resolve definition through struct access`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def _increment(x):
          return x + 1
          
      def <target>_double(x):
          return x * 2
          
      math = struct(inc = _increment, dbl = _double)
      
      math.<caret>dbl(42)
      """.trimIndent()
    )
  }

  @Test
  fun `does resolve struct itself`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def _increment(x):
          return x + 1
          
      def _double(x):
          return x * 2
          
      <target>math = struct(inc = _increment, dbl = _double)
      
      <caret>math.dbl(42)
      """.trimIndent()
    )
  }

  @Test
  fun `resolves nested structs`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def _increment(x):
          return x + 1
          
      def <target>_double(x):
          return x * 2
          
      math = struct(inc = _increment, dbl = _double)
      
      lib = struct(m = math, version = "1.2.3")
      
      lib.m.<caret>dbl(42)
      """.trimIndent()
    )
  }
  @Test
  fun `resolves inner part of nested structs`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def _increment(x):
          return x + 1
          
      def _double(x):
          return x * 2
          
      <target>math = struct(inc = _increment, dbl = _double)
      
      lib = struct(m = math, version = "1.2.3")
      
      lib.<caret>m.dbl(42)
      """.trimIndent()
    )
  }

  @Test
  fun `local variable hides containing function`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def foo():
          <target>foo = 5
          print(<caret>foo)
      """.trimIndent(),
    )
  }

  @Test
  fun `reference to self`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def <target>foo():
          print(<caret>foo)
      """.trimIndent(),
    )
  }

  @Test
  fun `forward reference in top-level scope`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      for i in range(10):
          if i == 9:
              print(<caret>value)
          <target>value = 1
      """.trimIndent(),
    )
  }

  @Test
  fun `forward reference in function scope`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def foo():
          for i in range(10):
              if i == 9:
                  print(<caret>value)
              <target>value = 1
      """.trimIndent(),
    )
  }

  @Test
  fun `comprehension reference from loop body`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      [<caret>x for <target>x, y in [(1, 2), (4, 5)] if y > 3]
      """.trimIndent(),
    )
  }

  @Test
  fun `comprehension reference from if`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      [x for x, <target>y in [(1, 2), (4, 5)] if <caret>y > 3]
      """.trimIndent(),
    )
  }

  @Test
  fun `first for in comprehension resolves to surrounding scope`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      <target>x = [[1]]
      [1 for x in <caret>x for x in x]
      """.trimIndent(),
    )
  }

  @Test
  fun `second for in comprehension resolves to comprehension scope`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      x = [[1]]
      [1 for <target>x in x for x in <caret>x]
      """.trimIndent(),
    )
  }

  // Comprehension tests below taken from:
  // https://github.com/bazelbuild/bazel/commit/29bdfa392bf8a551d0fad5cee4e425e042194bf0#diff-fa5ed5faf1b8b7ddd01110eabbdbf2279e16d035f403231d7d8ca354ba506062R182-R186

  @Test
  fun `comprehension scope f`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def foo(<target>x):
          x += [[j(x) for x in i(x)] + h(x) for x in f(<caret>x) if g(x)]
          return k(x)

      foo([[1]])
      """.trimIndent(),
    )
  }

  @Test
  fun `comprehension scope g`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def foo(x):
          x += [[j(x) for x in i(x)] + h(x) for <target>x in f(x) if g(<caret>x)]
          return k(x)

      foo([[1]])
      """.trimIndent(),
    )
  }

  @Test
  fun `comprehension scope h`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def foo(x):
          x += [[j(x) for x in i(x)] + h(<caret>x) for <target>x in f(x) if g(x)]
          return k(x)

      foo([[1]])
      """.trimIndent(),
    )
  }

  @Test
  fun `comprehension scope i`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def foo(x):
          x += [[j(x) for x in i(<caret>x)] + h(x) for <target>x in f(x) if g(x)]
          return k(x)

      foo([[1]])
      """.trimIndent(),
    )
  }

  @Test
  fun `comprehension scope j`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def foo(x):
          x += [[j(<caret>x) for <target>x in i(x)] + h(x) for x in f(x) if g(x)]
          return k(x)

      foo([[1]])
      """.trimIndent(),
    )
  }

  @Test
  fun `comprehension scope k`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def foo(<target>x):
          x += [[j(x) for x in i(x)] + h(x) for x in f(x) if g(x)]
          return k(<caret>x)

      foo([[1]])
      """.trimIndent(),
    )
  }

  @Test
  fun `dict comprehension with multiple fors`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      {
          <caret>k: v
          for x in [1]
          if x > 0
          for <target>k, v in [(1, 2), (3, 4)]
      }
      """.trimIndent(),
    )
  }

  @Test
  fun `qualified assignment does not declare a variable`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      foo = struct()
      foo.b = 1
      print(<caret>b)
      """.trimIndent(),
    )
  }

  @Test
  fun `qualified loop target does not declare a variable`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      foo = struct()
      for foo.b in []:
          print(<caret>b)
      """.trimIndent(),
    )
  }

  @Test
  fun `resolve to list assignment target`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      [a, <target>b] = f()
      <caret>b
      """.trimIndent(),
    )
  }

  @Test
  fun `resolve to list target nested in tuple`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      a, [<target>b] = f()
      <caret>b
      """.trimIndent(),
    )
  }

  @Test
  fun `resolve to parenthesized name target`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      (<target>p) = 1
      <caret>p
      """.trimIndent(),
    )
  }

  @Test
  fun `resolve to list loop target`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      for [a, <target>b] in []:
          print(<caret>b)
      """.trimIndent(),
    )
  }

  @Test
  fun `resolve to parenthesized loop target`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      for (<target>x) in []:
          print(<caret>x)
      """.trimIndent(),
    )
  }

  @Test
  fun `resolve to list comprehension target`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      [<caret>j for [i, <target>j] in []]
      """.trimIndent(),
    )
  }

  @Test
  fun `resolve to nested tuple target`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      a, (b, <target>c) = f()
      <caret>c
      """.trimIndent(),
    )
  }

  @Test
  fun `resolve to nested tuple loop target`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      for a, (b, <target>c) in []:
          print(<caret>c)
      """.trimIndent(),
    )
  }



  @Test
  fun `reassignment resolves to first binding`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def f():
          <target>x = 1
          <caret>x = 2
          return x
      """.trimIndent(),
    )
  }

  @Test
  fun `augmented assignment resolves to binding`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def f():
          <target>x = 1
          <caret>x += 1
          return x
      """.trimIndent(),
    )
  }

  @Test
  fun `throwaway name resolves to nothing`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      _ = 1
      print(<caret>_)
      """.trimIndent(),
    )
  }

  @Test
  fun `type alias used as value resolves to nothing`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      type A = int
      print(<caret>A)
      """.trimIndent(),
    )
  }

  @Test
  fun `type argument of cast resolves to type alias`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      type <target>A = int
      x = cast(<caret>A, 1)
      """.trimIndent(),
    )
  }

  @Test
  fun `type argument of isinstance resolves to type alias`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      type <target>A = int
      x = isinstance(1, <caret>A)
      """.trimIndent(),
    )
  }

  @Test
  fun `value argument of cast does not see type alias`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      type A = int
      x = cast(int, <caret>A)
      """.trimIndent(),
    )
  }

  @Test
  fun `type alias does not shadow a value`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      type A = int
      <target>A = 1
      print(<caret>A)
      """.trimIndent(),
    )
  }

  @Test
  fun `type alias used as value resolves to type alias with type checking on Bazel 10`() {
    syncWithTypeChecking(BazelRelease(10))
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      type <target>A = int
      print(<caret>A)
      """.trimIndent(),
    )
  }

  @Test
  fun `type alias used as value resolves to nothing with type checking on Bazel 9`() {
    syncWithTypeChecking(BazelRelease(9, 3))
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      type A = int
      print(<caret>A)
      """.trimIndent(),
    )
  }

  @Test
  fun `type parameter used as value resolves to nothing with type checking`() {
    syncWithTypeChecking(BazelRelease(10))
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def f[T](x: T):
          return <caret>T
      """.trimIndent(),
    )
  }

  @Test
  fun `load of type alias resolves with type checking on Bazel 10`() {
    syncWithTypeChecking(BazelRelease(10))
    resolveLoadedTypeAlias().shouldNotBeNull()
  }

  @Test
  fun `load of type alias resolves to nothing with type checking on Bazel 9`() {
    syncWithTypeChecking(BazelRelease(9, 3))
    resolveLoadedTypeAlias().shouldBeNull()
  }

  @Test
  fun `load of type alias resolves to nothing without type checking`() {
    resolveLoadedTypeAlias().shouldBeNull()
  }

  private fun resolveLoadedTypeAlias(): PsiElement? {
    myFixture.addFileToProject("BUILD", "")
    myFixture.addFileToProject("defs.bzl", "type A = int")
    myFixture.configureByText("test.bzl", """load("//:defs.bzl", "<caret>A")""")
    return runReadActionBlocking { myFixture.file.findReferenceAt(myFixture.caretOffset)?.resolve() }
  }

  private fun syncWithTypeChecking(release: BazelRelease) {
    myFixture.testBazel.sync {
      release(release)
      starlarkTypes(StarlarkTypeSemantics.default(release).copy(isStaticTypeCheckingEnabled = true))
    }
  }

  @Test
  fun `type parameter used as value resolves to nothing`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def f[T](x: T):
          return <caret>T
      """.trimIndent(),
    )
  }

  @Test
  fun `return type resolves to outer scope`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      <target>x = 1
      def f(x) -> <caret>x:
          pass
      """.trimIndent(),
    )
  }

  @Test
  fun `parameter type resolves to outer scope`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      <target>T = 1
      def f(x: <caret>T, T = 2):
          pass
      """.trimIndent(),
    )
  }

  @Test
  fun `type declaration binds the name`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      <target>x: int
      print(<caret>x)
      """.trimIndent(),
    )
  }

  @Test
  fun `type declaration in a function binds a local name`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      x = 1
      def f():
          <target>x: int
          return <caret>x
      """.trimIndent(),
    )
  }

  @Test
  fun `annotated assignment binds the name`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      <target>x: int = 1
      print(<caret>x)
      """.trimIndent(),
    )
  }

  @Test
  fun `parameter type resolves to type parameter`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      T = 1
      def f[<target>T](x: <caret>T):
          pass
      """.trimIndent(),
    )
  }

  @Test
  fun `return type resolves to type parameter`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def f[<target>T](x) -> <caret>T:
          pass
      """.trimIndent(),
    )
  }

  @Test
  fun `variadic parameter types resolve to type parameter`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def f[<target>T](*args: T, **kwargs: <caret>T):
          pass
      """.trimIndent(),
    )
  }

  @Test
  fun `nested function annotation resolves to outer type parameter`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def f[<target>T]():
          def g(x: <caret>T):
              pass
          return g
      """.trimIndent(),
    )
  }

  @Test
  fun `annotation in body resolves to type parameter`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def f[<target>T](x):
          y: <caret>T = x
      """.trimIndent(),
    )
  }

  @Test
  fun `local name in body shadows type parameter`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      def f[T](x):
          <target>T = 1
          return <caret>T
      """.trimIndent(),
    )
  }

  @Test
  fun `default value does not resolve to type parameter`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      <target>T = 1
      def f[T](x = <caret>T):
          pass
      """.trimIndent(),
    )
  }

  @Test
  fun `annotation resolves to type alias`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      type <target>IntList = list[int]
      def f(x: <caret>IntList):
          pass
      """.trimIndent(),
    )
  }

  @Test
  fun `alias value resolves to alias type parameter`() {
    myFixture.verifyTargetOfReferenceAtCaret(
      """
      T = 1
      type Pair[<target>T] = tuple[<caret>T, T]
      """.trimIndent(),
    )
  }
}
