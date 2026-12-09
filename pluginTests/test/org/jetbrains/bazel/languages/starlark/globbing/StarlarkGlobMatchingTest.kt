package org.jetbrains.bazel.languages.starlark.globbing

import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import org.jetbrains.bazel.languages.starlark.globbing.StarlarkGlob.MatchMode
import org.junit.jupiter.api.Test

/**
 * The tests with a "Bazel:" line are ports of `GlobTest`:
 * https://github.com/bazelbuild/bazel/blob/9.1.0/src/test/java/com/google/devtools/build/lib/vfs/GlobTest.java
 */
internal class StarlarkGlobMatchingTest {

  @Test
  fun `should match star wildcard`() {
    StarlarkGlob.partMatches("*", "foo").shouldBeTrue()
    StarlarkGlob.partMatches("*", "foo.bar").shouldBeTrue()

    StarlarkGlob.partMatches("*", "").shouldBeFalse()
  }

  @Test
  fun `should match question wildcard`() {
    StarlarkGlob.partMatches("f?o", "foo").shouldBeTrue()
    StarlarkGlob.partMatches("?oo", "foo").shouldBeTrue()

    StarlarkGlob.partMatches("f?o", "fo").shouldBeFalse()
    StarlarkGlob.partMatches("f?o", "fxxo").shouldBeFalse()
  }

  @Test
  fun `should match suffix wildcard`() {
    StarlarkGlob.partMatches("*.java", "Foo.java").shouldBeTrue()
    StarlarkGlob.partMatches("*.java", "Foo.java").shouldBeTrue()

    StarlarkGlob.partMatches("*.java", "Foo.kt").shouldBeFalse()
  }

  @Test
  fun `should match prefix wildcard`() {
    StarlarkGlob.partMatches("Foo*", "Foo").shouldBeTrue()
    StarlarkGlob.partMatches("Foo*", "FooBar").shouldBeTrue()

    StarlarkGlob.partMatches("Foo*", "BarFoo").shouldBeFalse()
  }

  @Test
  fun `should match double star special case`() {
    StarlarkGlob.partMatches("**", "anything").shouldBeTrue()

    StarlarkGlob.partMatches("**", "").shouldBeFalse()
  }

  /** Bazel: `testSpecialRegexCharacter`. The two stars make sure that the match uses a regex. */
  @Test
  fun `should match regex special characters literally`() {
    val names = listOf("a.b", "a+b", "a\\wb", "aab|a{1,2}[ab]", "\\|}[{[].+", "aab")
    val patterns = mapOf(
      "*a.b*" to "a.b",
      "*a+b*" to "a+b",
      "*a\\wb*" to "a\\wb",
      "*aab|a{1,2}[ab]*" to "aab|a{1,2}[ab]",
      "*\\|}[{[].+*" to "\\|}[{[].+",
    )
    for ((pattern, expected) in patterns) {
      for (name in names) {
        (StarlarkGlob.partMatches(pattern, name) == (name == expected)).shouldBeTrue()
      }
    }
  }

  /** Bazel: `testParenthesesInRegex`. A pattern with a wildcard drops its parentheses. */
  @Test
  fun `should drop parentheses in a pattern with a wildcard`() {
    for (pattern in listOf("*foo (bar)*", "(*foo bar*)", "*)((foo ))bar(*", "*foo (bar*", "*foo bar*)")) {
      StarlarkGlob.partMatches(pattern, "foo bar").shouldBeTrue()
      StarlarkGlob.partMatches(pattern, "foo (bar)").shouldBeFalse()
    }
  }

  /** Bazel: `testMatchesLiteralSegments`. */
  @Test
  fun `should match literal segments`() {
    for (literal in listOf("node_modules", ".venv", "a.b", "a+b", "a\\wb", "aab|a{1,2}[ab]")) {
      StarlarkGlob.partMatches(literal, literal).shouldBeTrue()
      StarlarkGlob.partMatches(literal, "other").shouldBeFalse()
    }
  }

  /** Bazel: `testMatchesLiteralParenthesesUsesLegacyRegex`. */
  @Test
  fun `should drop parentheses in a literal segment`() {
    for (literal in listOf("foo(bar)", "foo(bar", "foo)bar")) {
      StarlarkGlob.partMatches(literal, "foobar").shouldBeTrue()
      StarlarkGlob.partMatches(literal, "foo(bar)").shouldBeFalse()
    }
  }

  /** Bazel: `testMatchesCallWithNoCache`. */
  @Test
  fun `should match without a cache`() {
    StarlarkGlob.partMatches("*a*b", "CaCb").shouldBeTrue()
  }

  /** Bazel: `testWildcardMatchesNonAsciiCharacter`. */
  @Test
  fun `should match a non-ASCII character with a wildcard`() {
    StarlarkGlob.partMatches("test_*.py", "test_х.py").shouldBeTrue()
    StarlarkGlob.partMatches("*_*", "test_х.py").shouldBeTrue()
  }

  /** Bazel: `testHiddenFiles`. Only `*` and a pattern that starts with `.` match a hidden name. */
  @Test
  fun `should match hidden names only explicitly`() {
    StarlarkGlob.partMatches("*", ".hidden").shouldBeTrue()
    StarlarkGlob.partMatches("*", "..also.hidden").shouldBeTrue()
    StarlarkGlob.partMatches("*.hidden", ".hidden").shouldBeFalse()
    StarlarkGlob.partMatches("*.hidden", "not.hidden").shouldBeTrue()
    StarlarkGlob.partMatches(".*also*", "..also.hidden").shouldBeTrue()
  }

  /** Bazel: `testMatcherMethodRecursiveBelowDir`. */
  @Test
  fun `should match recursive pattern below a directory`() {
    val pattern = listOf("foo", "**", "*")
    patternMatches(pattern, "foo/bar").shouldBeTrue()
    patternMatches(pattern, "foo/bar/baz").shouldBeTrue()
    patternMatches(pattern, "foo").shouldBeFalse()
    patternMatches(pattern, "foob").shouldBeFalse()
    patternMatches(listOf("**", "foo"), "foo").shouldBeTrue()
  }

  @Test
  fun `should match the whole path in exact mode`() {
    patternMatches(listOf("src"), "src").shouldBeTrue()
    patternMatches(listOf("src"), "src/x").shouldBeFalse()
    patternMatches(listOf("src", "*.java"), "src").shouldBeFalse()
  }

  /** Bazel: `UnixGlob.matchesPrefix`, which `IgnoredSubdirectories` uses for `ignore_directories`. */
  @Test
  fun `should match a prefix of the path in prefix mode`() {
    StarlarkGlob.patternMatches(listOf("src"), "src/x", MatchMode.PREFIX, null).shouldBeTrue()
    StarlarkGlob.patternMatches(listOf("**", "node_modules"), "a/node_modules/b", MatchMode.PREFIX, null).shouldBeTrue()
    StarlarkGlob.patternMatches(listOf("src", "*.java"), "src", MatchMode.PREFIX, null).shouldBeFalse()
  }

  private fun patternMatches(pattern: List<String>, path: String): Boolean =
    StarlarkGlob.patternMatches(pattern, path, MatchMode.EXACT, null)
}
