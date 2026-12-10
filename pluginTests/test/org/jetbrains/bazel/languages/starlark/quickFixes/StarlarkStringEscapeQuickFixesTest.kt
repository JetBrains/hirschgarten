package org.jetbrains.bazel.languages.starlark.quickFixes

import io.kotest.matchers.collections.shouldBeEmpty
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.test.framework.BazelPathManager
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@BazelTestApplication
class StarlarkStringEscapeQuickFixesTest {
  private val myFixture by bazelCodeInsightFixture()

  @BeforeEach
  fun beforeEach() {
    myFixture.testDataPath = BazelPathManager.getTestFixture("starlark/quickFixes")
  }

  @Test
  fun `should escape the backslash of the invalid escape at the caret`() {
    myFixture.configureByFile("EscapeBackslash.bzl")
    myFixture.launchAction(myFixture.findSingleIntention(StarlarkBundle.message("quickfix.escape.backslash")))
    myFixture.checkResultByFile("EscapeBackslash.bzl.after")
  }

  @Test
  fun `should convert a literal with only invalid escapes to a raw string`() {
    myFixture.configureByFile("ConvertToRawString.bzl")
    myFixture.launchAction(myFixture.findSingleIntention(StarlarkBundle.message("quickfix.convert.to.raw.string")))
    myFixture.checkResultByFile("ConvertToRawString.bzl.after")
  }

  @Test
  fun `should not convert a literal with a valid escape to a raw string`() {
    myFixture.configureByText("BUILD", "x = \"a\\<caret>d\\n\"\n")
    myFixture.filterAvailableIntentions(StarlarkBundle.message("quickfix.convert.to.raw.string")).shouldBeEmpty()
  }

  @Test
  fun `should not convert a literal with an octal escape out of range to a raw string`() {
    myFixture.configureByText("BUILD", "x = \"a\\<caret>d\\400\"\n")
    myFixture.filterAvailableIntentions(StarlarkBundle.message("quickfix.convert.to.raw.string")).shouldBeEmpty()
  }
}
