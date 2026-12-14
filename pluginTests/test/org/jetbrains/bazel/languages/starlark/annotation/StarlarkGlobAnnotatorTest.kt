package org.jetbrains.bazel.languages.starlark.annotation

import org.jetbrains.bazel.languages.bazelversion.service.BazelVersionCheckerService
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.junit.jupiter.api.Test

@BazelTestApplication
class StarlarkGlobAnnotatorTest {
  private val myFixture by bazelCodeInsightFixture(testDataDir = "starlark/annotation")

  private val globMsg = StarlarkBundle.message("annotator.glob.empty")
  private val patternMsg = StarlarkBundle.message("annotator.glob.empty.pattern")

  private fun runWithBazel7VersionSet(action: () -> Unit) {
    val versionService = myFixture.project.getService(BazelVersionCheckerService::class.java)
    val oldState = versionService.state
    versionService.loadState(
      BazelVersionCheckerService.State().apply {
        currentBazelVersion = "7.7.0"
      }
    )
    try {
      action()
    }
    finally {
      versionService.loadState(oldState)
    }
  }

  @Test
  fun testNoArgsGlobAnnotator() {
    myFixture.configureByText(
      "BUILD",
      """
      java_library(
          name = "myLib",
          srcs = <error descr="$globMsg">glob</error>(),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun testNoArgsGlobAnnotatorForBazel7() {
    runWithBazel7VersionSet {
      myFixture.configureByText(
        "BUILD",
        """
      java_library(
          name = "myLib",
          srcs = glob,
      )
      """.trimIndent(),
      )
      myFixture.checkHighlighting(true, false, false)
    }
  }



  @Test
  fun testEmptyIncludesGlobAnnotator() {
    myFixture.configureByText(
      "BUILD",
      """
      java_library(
          name = "myLib",
          srcs = <error descr="$globMsg">glob</error>(include = []),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun testEmptyIncludesGlobAnnotatorForBazel7() {
    runWithBazel7VersionSet {
      myFixture.configureByText(
        "BUILD",
        """
      java_library(
          name = "myLib",
          srcs = glob(include = []),
      )
      """.trimIndent(),
      )
      myFixture.checkHighlighting(true, false, false)
    }
  }

  @Test
  fun testEmptyUnnamedIncludesGlobAnnotator() {
    myFixture.configureByText(
      "BUILD",
      """
      java_library(
          name = "myLib",
          srcs = <error descr="$globMsg">glob</error>([]),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun testEmptyUnnamedIncludesGlobAnnotatorForBazel7() {
    runWithBazel7VersionSet {
      myFixture.configureByText(
        "BUILD",
        """
      java_library(
          name = "myLib",
          srcs = glob([]),
      )
      """.trimIndent(),
      )
      myFixture.checkHighlighting(true, false, false)
    }
  }

  @Test
  fun testEmptyGlobAnnotator() {
    myFixture.addFileToProject("example1.java", "")
    myFixture.addFileToProject("example2.java", "")
    myFixture.configureByText(
      "BUILD",
      """
      java_library(
          name = "myLib",
          srcs = <error descr="$globMsg">glob</error>(["*.java"], exclude=["example*.java"]),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun testEmptyGlobAnnotatorForBazel7() {
    runWithBazel7VersionSet {
      myFixture.addFileToProject("example1.java", "")
      myFixture.addFileToProject("example2.java", "")
      myFixture.configureByText(
        "BUILD",
        """
      java_library(
          name = "myLib",
          srcs = glob(["*.java"], exclude=["example*.java"]),
      )
      """.trimIndent(),
      )
      myFixture.checkHighlighting(true, false, false)
    }
  }

  @Test
  fun testUnresolvedGlobPatternsAnnotator() {
    myFixture.configureByText(
      "BUILD",
      """
      java_library(
          name = "myLib",
          srcs = <error descr="$globMsg">glob</error>([<warning descr="$patternMsg">"**/*.nonexistent"</warning>]),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun testGlobAnnotatorIsRevalidatedAfterPatternEdit() {
    myFixture.addFileToProject("example.java", "")
    myFixture.configureByText(
      "BUILD",
      """
      java_library(
          name = "myLib",
          srcs = <error descr="$globMsg">glob</error>([<warning descr="$patternMsg">"*.x<caret>"</warning>]),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)

    myFixture.type("\bjava")

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun testUnresolvedGlobPatternsAnnotatorForBazel7() {
    runWithBazel7VersionSet {
      myFixture.configureByText(
        "BUILD",
        """
      java_library(
          name = "myLib",
          srcs = glob(["**/*.nonexistent"]),
      )
      """.trimIndent(),
      )
      myFixture.checkHighlighting(true, false, false)
    }
  }

  @Test
  fun testSomeUnresolvedGlobPatternsAnnotator() {
    myFixture.addFileToProject("example1.java", "")
    myFixture.addFileToProject("example2.kt", "")
    myFixture.configureByText(
      "BUILD",
      """
      java_library(
          name = "myLib",
          srcs = glob([<warning descr="$patternMsg">"**/*.nonexistent"</warning>, "*.java"]),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun testEmptyGlobAllowedAnnotator() {
    myFixture.configureByText(
      "BUILD",
      """
      java_library(
          name = "myLib",
          srcs = glob(["*.java"], ["example*.java"], allow_empty = True),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun testUnresolvedGlobPatternsAllowedAnnotator() {
    myFixture.configureByText(
      "BUILD",
      """
      java_library(
          name = "myLib",
          srcs = glob(["**/*.nonexistent"], allow_empty = True),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun testEmptyGlobNotAllowedAnnotatorForBazel7() {
    runWithBazel7VersionSet {
      myFixture.configureByText(
        "BUILD",
        """
      java_library(
          name = "myLib",
          srcs = <error descr="$globMsg">glob</error>([<warning descr="$patternMsg">"*.java"</warning>], allow_empty = False),
      )
      """.trimIndent(),
      )
      myFixture.checkHighlighting(true, false, false)
    }
  }

  @Test
  fun testUnresolvedGlobPatternsNotAllowedAnnotatorForBazel7() {
    runWithBazel7VersionSet {
      myFixture.configureByText(
        "BUILD",
        """
      java_library(
          name = "myLib",
          srcs = <error descr="$globMsg">glob</error>([<warning descr="$patternMsg">"**/*.nonexistent"</warning>], allow_empty = False),
      )
      """.trimIndent(),
      )
      myFixture.checkHighlighting(true, false, false)
    }
  }

  @Test
  fun testBareGlobNameIsNotAnnotated() {
    myFixture.configureByText(
      "BUILD",
      """
      java_library(
          name = "myLib",
          srcs = glob,
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun testQualifiedGlobIsNotAnnotated() {
    myFixture.configureByText(
      "BUILD",
      """
      java_library(
          name = "myLib",
          srcs = native.glob(["*.missing"]),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun testEmptyPatternAnnotator() {
    val empty = StarlarkBundle.message("annotator.glob.pattern.empty")
    myFixture.configureByText(
      "BUILD",
      """
      java_library(
          name = "myLib",
          srcs = <error descr="$globMsg">glob</error>([<error descr="$empty">""</error>]),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun testEmptyPatternNextToMatchingPatternAnnotator() {
    val empty = StarlarkBundle.message("annotator.glob.pattern.empty")
    myFixture.addFileToProject("Main.java", "")
    myFixture.configureByText(
      "BUILD",
      """
      java_library(
          name = "myLib",
          srcs = glob(["*.java", <error descr="$empty">""</error>]),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun testMalformedIncludePatternsAnnotator() {
    val absolute = StarlarkBundle.message("annotator.glob.pattern.absolute")
    val emptySegment = StarlarkBundle.message("annotator.glob.pattern.empty.segment")
    val segment = StarlarkBundle.message("annotator.glob.pattern.illegal.segment", "..")
    val recursive = StarlarkBundle.message("annotator.glob.pattern.recursive.wildcard")
    val questionMark = StarlarkBundle.message("annotator.glob.pattern.question.mark")
    myFixture.configureByText(
      "BUILD",
      """
      java_library(
          name = "myLib",
          srcs = glob(
              include = [
                  <error descr="$absolute">"/abs"</error>,
                  <error descr="$emptySegment">"a//b"</error>,
                  <error descr="$segment">"../x"</error>,
                  <error descr="$recursive">"a**/b"</error>,
                  <error descr="$questionMark">"a?.txt"</error>,
                  "*.java",
                  "a[b].txt",
                  "b(c).txt",
                  "d{e}.txt",
              ],
              allow_empty = True,
          ),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun testExactExcludePatternsAnnotator() {
    myFixture.configureByText(
      "BUILD",
      """
      java_library(
          name = "myLib",
          srcs = glob(
              ["*.java"],
              exclude = ["", "/abs", "../x", "a//b", "a/./b", "x/", "a[b].txt"],
              allow_empty = True,
          ),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun testWildcardExcludePatternsAnnotator() {
    val absolute = StarlarkBundle.message("annotator.glob.pattern.absolute")
    val emptySegment = StarlarkBundle.message("annotator.glob.pattern.empty.segment")
    val parentSegment = StarlarkBundle.message("annotator.glob.pattern.illegal.segment", "..")
    val currentSegment = StarlarkBundle.message("annotator.glob.pattern.illegal.segment", ".")
    val recursive = StarlarkBundle.message("annotator.glob.pattern.recursive.wildcard")
    myFixture.configureByText(
      "BUILD",
      """
      java_library(
          name = "myLib",
          srcs = glob(
              ["*.java"],
              exclude = [
                  <error descr="$parentSegment">"../*.txt"</error>,
                  <error descr="$absolute">"/*.txt"</error>,
                  <error descr="$currentSegment">"./*.txt"</error>,
                  <error descr="$emptySegment">"a//*.txt"</error>,
                  <error descr="$parentSegment">"../?.txt"</error>,
                  <error descr="$recursive">"a**/b"</error>,
                  <error descr="$recursive">"a**"</error>,
                  <error descr="$recursive">"k**/*.t?t"</error>,
                  "a**/*.txt",
                  "../**/*.txt",
                  "/**/*.txt",
                  "?how.txt",
                  "a/**",
                  "**/x",
                  "[*].txt",
              ],
              allow_empty = True,
          ),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun testMalformedPositionalExcludePatternAnnotator() {
    val recursive = StarlarkBundle.message("annotator.glob.pattern.recursive.wildcard")
    myFixture.configureByText(
      "BUILD",
      """
      java_library(
          name = "myLib",
          srcs = glob(["*.java"], [<error descr="$recursive">"a**/b"</error>], allow_empty = True),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun testExcludePatternMatchingNoFileAnnotator() {
    myFixture.addFileToProject("Main.java", "")
    myFixture.configureByText(
      "BUILD",
      """
      java_library(
          name = "myLib",
          srcs = glob(["*.java"], exclude = ["Nothing.java", "**/nothing/*.java"]),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  /** Bazel 9.1.0 and 7.7.1 decode an octal escape, but they keep `\x` as text, so `"M\x61in.java"` matches no file. */
  @Test
  fun testPatternWithEscapeSequenceAnnotator() {
    val segment = StarlarkBundle.message("annotator.glob.pattern.illegal.segment", "..")
    val escape = StarlarkBundle.message("annotator.invalid.escape.sequence", "\\x")
    myFixture.addFileToProject("Main.java", "")
    myFixture.configureByText(
      "BUILD",
      """
      java_library(
          name = "myLib",
          srcs = glob(["M\141in.java", <error descr="$segment">"\056\056/x"</error>, <warning descr="$patternMsg">"M<error descr="$escape">\x</error>61in.java"</warning>]),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun testNonAsciiPatternAnnotator() {
    val name = "\u0442\u0435\u0441\u0442"
    myFixture.addFileToProject("$name.txt", "")
    myFixture.configureByText(
      "BUILD",
      """
      filegroup(
          name = "files",
          srcs = glob(["$name.txt", "${name.first()}*.txt"]),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  /** BAZEL-2944: the include list of the inner glob is a reference, so the matcher does not know its patterns. */
  @Test
  fun testGlobWithReferenceIncludeIsNotEmptyAnnotator() {
    myFixture.addFileToProject("Main.java", "")
    myFixture.addFileToProject("Generated.java", "")
    myFixture.configureByText(
      "BUILD",
      """
      GENERATED_FILES = ["Generated.java"]

      java_library(
          name = "myLib",
          srcs = glob(
              ["*.java"],
              exclude = glob(GENERATED_FILES),
          ),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun testGlobWithUnknownIncludePatternIsNotEmptyAnnotator() {
    myFixture.configureByText(
      "BUILD",
      """
      PATTERN = "*.java"

      java_library(
          name = "myLib",
          srcs = glob([PATTERN]) + glob(["*.kt"] + [PATTERN]),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun testGlobWithKeywordArgumentsDictIsNotEmptyAnnotator() {
    myFixture.configureByText(
      "BUILD",
      """
      GLOB_ARGS = {"include": ["*.java"]}

      java_library(
          name = "myLib",
          srcs = glob(**GLOB_ARGS),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun testGlobWithKnownMissingPatternIsEmptyAnnotator() {
    myFixture.configureByText(
      "BUILD",
      """
      java_library(
          name = "myLib",
          srcs = <error descr="$globMsg">glob</error>([<warning descr="$patternMsg">"*.java"</warning>], exclude = glob(["*.kt"], allow_empty = True)),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  /** BAZEL-3731: a glob does not go into a subpackage, so `"sub/**/*.java"` matches no file. */
  @Test
  fun testPatternMatchingOnlySubpackageFilesAnnotator() {
    myFixture.addFileToProject("src/Main.java", "")
    myFixture.addFileToProject("sub/BUILD", "")
    myFixture.addFileToProject("sub/Sub.java", "")
    myFixture.configureByText(
      "BUILD",
      """
      java_library(
          name = "myLib",
          srcs = glob(["src/**/*.java", <warning descr="$patternMsg">"sub/**/*.java"</warning>, <warning descr="$patternMsg">"none/**/*.java"</warning>]),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  /** BAZEL-3731: with the default 'exclude_directories = 1', a pattern that matches only a directory matches no file. */
  @Test
  fun testPatternMatchingOnlyDirectoryAnnotator() {
    myFixture.addFileToProject("Main.java", "")
    myFixture.addFileToProject("data/a.txt", "")
    myFixture.configureByText(
      "BUILD",
      """
      filegroup(
          name = "files",
          srcs = glob(["*.java", <warning descr="$patternMsg">"dat*"</warning>]),
      )

      filegroup(
          name = "dirs",
          srcs = glob(["dat*"], exclude_directories = 0),
      )
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun testMalformedPatternOutsideOfGlobAnnotator() {
    myFixture.configureByText(
      "BUILD",
      """
      exports_files([""])
      """.trimIndent(),
    )
    myFixture.checkHighlighting(true, false, false)
  }
}
