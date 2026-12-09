package org.jetbrains.bazel.languages.starlark.globbing

import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * The tests with a "Bazel:" line are ports of `GlobTestBase` and `GlobTest`:
 * https://github.com/bazelbuild/bazel/blob/9.1.0/src/test/java/com/google/devtools/build/lib/skyframe/GlobTestBase.java
 * https://github.com/bazelbuild/bazel/blob/9.1.0/src/test/java/com/google/devtools/build/lib/vfs/GlobTest.java
 *
 * Each test checks the result of [StarlarkGlob.execute] and the answer of [StarlarkGlob.match] for each path of the package.
 */
@BazelTestApplication
internal class StarlarkGlobBazelCasesTest {
  private val myFixture by bazelCodeInsightFixture()

  private lateinit var pkg: VirtualFile

  /** Bazel: the package layout of `GlobTestBase`. The directory `a2/b2` is a subpackage. */
  @BeforeEach
  fun createPackage() {
    pkg = myFixture.tempDirFixture.findOrCreateDir("pkg")
    for (dir in listOf("foo/bar/wiz", "foo/barnacle/wiz", "food/barnacle/wiz", "fool/barnacle/wiz", "a1/b1/c", "a2/b2/c")) {
      myFixture.tempDirFixture.findOrCreateDir("pkg/$dir")
    }
    for (file in listOf("BUILD", "foo/bar/wiz/file", "a2/b2/BUILD")) {
      myFixture.addFileToProject("pkg/$file", "")
    }
  }

  /** Bazel: `testSimple`, `testStartsWithStar`, `testEndsWithStar`, `testMiddleStar`, `testTwoMiddleStars` and their variants. */
  @Test
  fun `star wildcards in one segment`() {
    assertFilesAndDirs(listOf("food"), "food")
    assertFilesAndDirs(listOf("*oo"), "foo")
    assertFilesAndDirs(listOf("*f*o"), "foo")
    assertFilesAndDirs(listOf("foo*"), "foo", "food", "fool")
    assertFilesAndDirs(listOf("f*oo*"), "foo", "food", "fool")
    assertFilesAndDirs(listOf("f*o"), "foo")
    assertFilesAndDirs(listOf("f*o*o"), "foo")
  }

  /** Bazel: `testSingleStarPatternWithNamedChild`, `testSingleStarPatternWithChildGlob`, `testSingleStarAsChildGlob`. */
  @Test
  fun `star wildcards in several segments`() {
    assertFilesAndDirs(listOf("*/bar"), "foo/bar")
    assertFilesAndDirs(listOf("*/bar*"), "foo/bar", "foo/barnacle", "food/barnacle", "fool/barnacle")
    assertFilesAndDirs(listOf("foo/*/wiz"), "foo/bar/wiz", "foo/barnacle/wiz")
  }

  /** Bazel: `testDeepSubpackages`. */
  @Test
  fun `wildcards do not enter a subpackage`() {
    assertFilesAndDirs(listOf("*/*/c"), "a1/b1/c")
  }

  /** Bazel: `testNoAsteriskAndFilesDontExist`, `testSingleAsteriskUnderNonexistentDirectory`, `testGlobUnderFile` and the `**` variants. */
  @Test
  fun `patterns under a missing path or under a file match nothing`() {
    assertFilesAndDirs(listOf("ceci/n'est/pas/une/globbe"))
    assertFilesAndDirs(listOf("not-there/*"))
    assertFilesAndDirs(listOf("not-there/**"))
    assertFilesAndDirs(listOf("foo/bar/wiz/file/*"))
    assertFilesAndDirs(listOf("foo/bar/wiz/file/**"))
  }

  /** Bazel: `testGlobDoesNotCrossPackageBoundary`. */
  @Test
  fun `glob does not cross a package boundary`() {
    myFixture.addFileToProject("pkg/foo/BUILD", "")
    assertFilesAndDirs(listOf("f*/*"), "food/barnacle", "fool/barnacle")
  }

  /** Bazel: `testGlobDirectoryMatchDoesNotCrossPackageBoundary`, `testStarStarDoesNotCrossPackageBoundary`. */
  @Test
  fun `directory match does not cross a package boundary`() {
    myFixture.addFileToProject("pkg/foo/bar/BUILD", "")
    assertFilesAndDirs(listOf("foo/*"), "foo/barnacle")
    assertFilesAndDirs(listOf("foo/**"), "foo/barnacle/wiz", "foo/barnacle", "foo")
  }

  /** Bazel: `testDoubleStar` and `testDoubleDoubleStar`. The result has no subpackage and not the package directory. */
  @Test
  fun `double star returns the package content without the package directory`() {
    val expected = arrayOf(
      "a1/b1/c", "a1/b1", "a1", "a2",
      "foo/bar/wiz", "foo/bar/wiz/file", "foo/bar", "foo/barnacle/wiz", "foo/barnacle", "foo",
      "food/barnacle/wiz", "food/barnacle", "food", "fool/barnacle/wiz", "fool/barnacle", "fool",
      "BUILD",
    )
    assertFilesAndDirs(listOf("**"), *expected)
    assertFilesAndDirs(listOf("**/**"), *expected)
  }

  /** Bazel: `testDoubleStarExcludeDirs`. */
  @Test
  fun `double star with excluded directories returns the files`() {
    assertFiles(listOf("**"), "foo/bar/wiz/file", "BUILD")
    assertFiles(listOf("**/**"), "foo/bar/wiz/file", "BUILD")
  }

  /** Bazel: `testDirectoryWithDoubleStar`, `testDoubleStarPatternWithNamedChild`, `testDoubleStarPatternWithChildGlob`. */
  @Test
  fun `double star matches zero or more segments`() {
    assertFilesAndDirs(listOf("foo/**"), "foo/bar/wiz", "foo/bar/wiz/file", "foo/bar", "foo/barnacle/wiz", "foo/barnacle", "foo")
    assertFilesAndDirs(listOf("**/bar"), "foo/bar")
    assertFilesAndDirs(listOf("**/ba*"), "foo/bar", "foo/barnacle", "food/barnacle", "fool/barnacle")
  }

  /** Bazel: `testDoubleStarAsChildGlob`. */
  @Test
  fun `double star as a child glob`() {
    myFixture.addFileToProject("pkg/foo/barnacle/wiz/wiz", "")
    myFixture.tempDirFixture.findOrCreateDir("pkg/foo/barnacle/baz/wiz")
    assertFilesAndDirs(listOf("foo/**/wiz"), "foo/bar/wiz", "foo/barnacle/wiz", "foo/barnacle/baz/wiz", "foo/barnacle/wiz/wiz")
  }

  /** Bazel: `GlobTestBase.testHiddenFiles`. */
  @Test
  fun `hidden names match only explicitly`() {
    for (dir in listOf(".hidden", "..also.hidden", "not.hidden")) {
      myFixture.tempDirFixture.findOrCreateDir("pkg/$dir")
    }
    assertFilesAndDirs(listOf("*"), "..also.hidden", ".hidden", "BUILD", "a1", "a2", "foo", "food", "fool", "not.hidden")
    assertFilesAndDirs(listOf("*.hidden"), "not.hidden")
  }

  /** Bazel: `GlobTest.testMultiplePatternsWithOverlap`. */
  @Test
  fun `overlapping patterns return each path once`() {
    assertFilesAndDirs(listOf("food", "xxx", "*"), "BUILD", "a1", "a2", "foo", "food", "fool")
  }

  /** Bazel: `GlobTest.testExcludeFiltering`. */
  @Test
  fun `exclude patterns filter the results`() {
    for (file in listOf("x/a/A.java", "x/a/B.java", "x/a/b/C.java", "x/c.cc")) {
      myFixture.addFileToProject("pkg/$file", "")
    }
    val all = arrayOf("a/A.java", "a/B.java", "a/b/C.java", "c.cc")
    assertExcludes("**/*.java", base = "x", "c.cc")
    assertExcludes("a/**/*.java", base = "x", "c.cc")
    assertExcludes("**/nomatch.*", base = "x", *all)
    assertExcludes("a/A.java", base = "x", "a/B.java", "a/b/C.java", "c.cc")
    assertExcludes("a/?.java", base = "x", "a/b/C.java", "c.cc")
    assertExcludes("a/*/C.java", base = "x", "a/A.java", "a/B.java", "c.cc")
    assertExcludes("**", base = "x")
    assertExcludes("**/**", base = "x")
    assertExcludes("**/A.java", base = "x", "a/B.java", "a/b/C.java", "c.cc")
  }

  /**
   * Bazel 9.1.0 and 7.7.1 give the same results for these exclude patterns.
   * A head-tail pattern compares only strings, so the head `a` also matches the directory `abc`.
   * A pattern that Bazel rejects excludes nothing here, and the annotator reports it.
   */
  @Test
  fun `exclude patterns match as in Bazel`() {
    for (file in listOf("y/show.txt", "y/keep.txt", "y/abc/x.txt", "y/sh(o)w.txt")) {
      myFixture.addFileToProject("pkg/$file", "")
    }
    val all = arrayOf("abc/x.txt", "keep.txt", "sh(o)w.txt", "show.txt")
    assertExcludes("../**/*.txt", base = "y", *all, include = "**/*.txt")
    assertExcludes("/**/*.txt", base = "y", *all, include = "**/*.txt")
    assertExcludes("a//**/*.txt", base = "y", *all, include = "**/*.txt")
    assertExcludes("a**/*.txt", base = "y", "keep.txt", "sh(o)w.txt", "show.txt", include = "**/*.txt")
    assertExcludes("sh**/*.txt", base = "y", "abc/x.txt", "keep.txt", include = "**/*.txt")
    assertExcludes("**/*", base = "y", include = "**/*.txt")
    assertExcludes("abc/**/*", base = "y", "keep.txt", "sh(o)w.txt", "show.txt", include = "**/*.txt")
    assertExcludes("sh(o)w.*", base = "y", "abc/x.txt", "keep.txt", "show.txt", include = "**/*.txt")
    assertExcludes("sh(o)w.txt", base = "y", "abc/x.txt", "keep.txt", "show.txt", include = "**/*.txt")
    assertExcludes("*(o)w.txt", base = "y", "abc/x.txt", "keep.txt", "show.txt", include = "**/*.txt")
    assertExcludes("?how.txt", base = "y", "abc/x.txt", "keep.txt", "sh(o)w.txt", include = "**/*.txt")
    assertExcludes("../*.txt", base = "y", *all, include = "**/*.txt")
  }

  /** Bazel: `GlobTest.testParenthesesInRegex`. Only a pattern without a wildcard matches a name with parentheses. */
  @Test
  fun `parentheses in a pattern with a wildcard are dropped`() {
    myFixture.addFileToProject("pkg/z/foo bar", "")
    myFixture.addFileToProject("pkg/z/foo (bar)", "")
    val base = pkg.findChild("z")!!
    for (pattern in listOf("*foo (bar)*", "(*foo bar*)", "*)((foo ))bar(*", "*foo (bar*", "*foo bar*)")) {
      assertGlob(StarlarkGlob.forPath(base).addPatterns(listOf(pattern)).build(), base, "foo bar")
    }
    assertGlob(StarlarkGlob.forPath(base).addPatterns(listOf("foo (bar)")).build(), base, "foo (bar)")
  }

  /** A pattern without a wildcard matches the whole path, not a directory above the path. */
  @Test
  fun `exact pattern does not match a path below it`() {
    assertFiles(listOf("foo/bar/wiz"))
    assertFilesAndDirs(listOf("foo/bar/wiz"), "foo/bar/wiz")
  }

  private fun assertFilesAndDirs(patterns: List<String>, vararg expected: String) =
    assertGlob(StarlarkGlob.forPath(pkg).addPatterns(patterns).setExcludeDirectories(false).withPackageFilter().build(), pkg, *expected)

  private fun assertFiles(patterns: List<String>, vararg expected: String) =
    assertGlob(StarlarkGlob.forPath(pkg).addPatterns(patterns).withPackageFilter().build(), pkg, *expected)

  private fun assertExcludes(exclude: String, base: String, vararg expected: String, include: String = "**") {
    val dir = pkg.findChild(base)!!
    withClue("exclude = [\"$exclude\"]") {
      assertGlob(StarlarkGlob.forPath(dir).addPatterns(listOf(include)).addExcludes(listOf(exclude)).build(), dir, *expected)
    }
  }

  /** The filter of [StarlarkGlobCall]: the glob does not enter a directory with a BUILD file. */
  private fun StarlarkGlob.Builder.withPackageFilter(): StarlarkGlob.Builder =
    setDirectoryFilter { dir -> dir == pkg || dir.findChild("BUILD") == null }

  private fun assertGlob(glob: StarlarkGlob, base: VirtualFile, vararg expected: String) {
    val result = ProgressManager.getInstance().runProcess<List<VirtualFile>>({ glob.execute() }, EmptyProgressIndicator())
    result.map { VfsUtilCore.getRelativePath(it, base)!! }.toSet() shouldBe expected.toSet()

    VfsUtilCore.iterateChildrenRecursively(base, null) { file ->
      val path = VfsUtilCore.getRelativePath(file, base)!!
      withClue("match(\"$path\")") { glob.match(file) shouldBe (path in expected) }
      true
    }
  }
}
