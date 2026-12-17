package org.jetbrains.bazel.languages.starlark.completion

import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldNotContainAll
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.jetbrains.bazel.test.framework.completeBasicLookupStrings
import org.jetbrains.bazel.test.framework.testBazel
import org.jetbrains.bazel.test.framework.testproject.projectDirectories
import org.jetbrains.bazel.test.framework.testproject.writeFile
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@BazelTestApplication
class BazelLoadSybmolsCompletionTest {

  private val myFixture by bazelCodeInsightFixture()
  private val testBazel get() = myFixture.testBazel

  @BeforeEach
  fun setUp() {
    testBazel.projectDirectories()
  }

  @Test
  fun `should omit private symbols`() {
    testBazel.writeFile("defs.bzl", """
      _foo = 3
      _bar = 4
      foo = _foo
      foobar = _foo + _bar
    """.trimIndent())

    myFixture.configureByText("BUILD.bazel", """
      load(":defs.bzl", "<caret>
    """.trimIndent())
    myFixture.type("f")

    val lookups = myFixture.completeBasicLookupStrings()

    lookups shouldContainAll listOf("\"foo\"", "\"foobar\"")
    lookups shouldNotContainAll listOf("\"_foo\"")
  }

  @Test
  fun `should complete within while omitting private symbols`() {
    testBazel.writeFile("defs.bzl", """
      _internal_const = 42
      foo_const = _internal_const
      bar_const = _internal_const + 1
    """.trimIndent())
    myFixture.configureByText("BUILD.bazel", """
      load(":defs.bzl", "<caret>
    """.trimIndent())
    myFixture.type("_")

    val lookups = myFixture.completeBasicLookupStrings()

    lookups shouldContainAll listOf("\"foo_const\"", "\"bar_const\"")
    lookups shouldNotContainAll listOf("\"_internal_const\"")
  }
}
