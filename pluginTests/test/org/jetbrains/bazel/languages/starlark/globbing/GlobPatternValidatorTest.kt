package org.jetbrains.bazel.languages.starlark.globbing

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.junit.jupiter.api.Test

/**
 * The tests with a "Bazel:" line are ports of `GlobTest` and `GlobTestBase`:
 * https://github.com/bazelbuild/bazel/blob/9.1.0/src/test/java/com/google/devtools/build/lib/vfs/GlobTest.java
 * https://github.com/bazelbuild/bazel/blob/9.1.0/src/test/java/com/google/devtools/build/lib/skyframe/GlobTestBase.java
 */
@BazelTestApplication
internal class GlobPatternValidatorTest {

  /** Bazel: `GlobTest.testIllegalPatterns` and `GlobTestBase.testIllegalPatterns`. */
  @Test
  fun `illegal include patterns are rejected`() {
    for (pattern in listOf("foo**bar", "?", "", ".", "/foo", "./foo", "foo/", "foo/./bar", "../foo/bar", "foo//bar")) {
      GlobPatternValidator.validateInclude(pattern).shouldNotBeNull()
    }
  }

  /** Bazel: `GlobTestBase.testIllegalRecursivePatterns`. */
  @Test
  fun `recursive wildcard that is not a full segment is rejected`() {
    val recursive = StarlarkBundle.message("annotator.glob.pattern.recursive.wildcard")
    for (pattern in listOf("**fo", "fo**", "**fo**", "fo**fo", "fo**fo**fo")) {
      for (prefix in listOf("", "*/", "**/", "ba/")) {
        GlobPatternValidator.validateInclude(prefix + pattern) shouldBe recursive
      }
      for (suffix in listOf("", "/*", "/**", "/ba")) {
        GlobPatternValidator.validateInclude(pattern + suffix) shouldBe recursive
      }
    }
  }

  @Test
  fun `each include rule has its message`() {
    GlobPatternValidator.validateInclude("") shouldBe StarlarkBundle.message("annotator.glob.pattern.empty")
    GlobPatternValidator.validateInclude("/foo") shouldBe StarlarkBundle.message("annotator.glob.pattern.absolute")
    GlobPatternValidator.validateInclude("foo//bar") shouldBe StarlarkBundle.message("annotator.glob.pattern.empty.segment")
    GlobPatternValidator.validateInclude("foo/") shouldBe StarlarkBundle.message("annotator.glob.pattern.empty.segment")
    GlobPatternValidator.validateInclude("./foo") shouldBe StarlarkBundle.message("annotator.glob.pattern.illegal.segment", ".")
    GlobPatternValidator.validateInclude("../foo") shouldBe StarlarkBundle.message("annotator.glob.pattern.illegal.segment", "..")
    GlobPatternValidator.validateInclude("foo?") shouldBe StarlarkBundle.message("annotator.glob.pattern.question.mark")
  }

  @Test
  fun `valid include patterns are accepted`() {
    for (pattern in listOf("*", "**", "**/**", "foo", "foo/*/wiz", "**/ba*", "foo/**/wiz", ".*also*", "a[b].txt", "b(c).txt", "d{e}.txt")) {
      GlobPatternValidator.validateInclude(pattern).shouldBeNull()
    }
  }

  /** Bazel: `UnixGlob.removeExcludes` takes a pattern without a wildcard as an exact path, with no check. */
  @Test
  fun `exact exclude paths are accepted`() {
    for (pattern in listOf("", "/abs", "../x", "a//b", "a/./b", "x/", ".", "..", "a/A.java", "foo (bar)")) {
      GlobPatternValidator.validateExclude(pattern).shouldBeNull()
    }
  }

  /** Bazel: `UnixGlob.removeExcludes` matches a head-tail pattern by its prefix and its suffix, with no check. */
  @Test
  fun `head-tail exclude patterns are accepted`() {
    for (pattern in listOf("**/*", "**/*.java", "a/**/*.java", "../**/*.txt", "/**/*.txt", "a//**/*.txt", "a**/*.txt", "sh**/*.txt")) {
      GlobPatternValidator.validateExclude(pattern).shouldBeNull()
    }
  }

  @Test
  fun `other exclude patterns must pass the path rules`() {
    for (pattern in listOf("../*.txt", "/*.txt", "./*.txt", "a//*.txt", "*.txt/", "../?.txt", "a/../*.txt", "a**/b", "a**", "k**/*.t?t")) {
      GlobPatternValidator.validateExclude(pattern).shouldNotBeNull()
    }
    for (pattern in listOf("?how.txt", "a/?.java", "a/*/C.java", "**", "**/**", "**/nomatch.*", "a/**", "[*].txt")) {
      GlobPatternValidator.validateExclude(pattern).shouldBeNull()
    }
  }

  @Test
  fun `head-tail split uses the first occurrence`() {
    GlobPatternValidator.splitHeadTail("a/**/*.java") shouldBe ("a/" to ".java")
    GlobPatternValidator.splitHeadTail("**/*") shouldBe ("" to "")
    GlobPatternValidator.splitHeadTail("a/**/*/**/*.java").shouldBeNull()
    GlobPatternValidator.splitHeadTail("k**/*.t?t").shouldBeNull()
    GlobPatternValidator.splitHeadTail("a/**/b").shouldBeNull()
  }
}
