package org.jetbrains.bazel.ui.console.filter

import com.intellij.execution.filters.Filter
import com.intellij.execution.filters.OpenFileHyperlinkInfo
import com.intellij.openapi.application.readAction
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.persistent.PersistentFS
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.testproject.createDirectory
import org.jetbrains.bazel.test.framework.testproject.testBazelProjectFixture
import org.jetbrains.bazel.test.framework.testproject.workspaceRoot
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.pathString

private const val TEST_LINE_PREFIX = "it really doesn't matter what is here"

@BazelTestApplication
class AbsoluteAndRelativePathsConsoleFilterTest {
  private val testBazel by testBazelProjectFixture()
  private lateinit var filter: AbsoluteAndRelativePathsConsoleFilter

  @BeforeEach
  fun setUp() {
    // given
    filter = AbsoluteAndRelativePathsConsoleFilter(testBazel.project)
  }

  @Test
  fun `should match an absolute path without coordinates`() {
    // given
    val path = createPathInProject("some/path/in/the/project")

    val line = "$TEST_LINE_PREFIX $path blah blah blah\n"

    // when
    val result = filter.applyFilter(line, line.length)

    // then
    result.resultItems.size shouldBe 1

    val expectedStartOffset = TEST_LINE_PREFIX.length + 1
    result.resultItems[0].shouldHave(
      expectedStartOffset = expectedStartOffset,
      expectedEndOffset = expectedStartOffset + path.pathString.length,
      expectedPath = path,
    )
  }

  @Test
  fun `should match a relative to project root path without coordinates`() {
    // given
    val relativePath = "some/path/in/the/project"
    val path = createPathInProject(relativePath)

    val line = "$TEST_LINE_PREFIX $relativePath blah blah blah\n"

    // when
    val result = filter.applyFilter(line, line.length)

    // then
    result.resultItems.size shouldBe 1

    val expectedStartOffset = TEST_LINE_PREFIX.length + 1
    result.resultItems[0].shouldHave(
      expectedStartOffset = expectedStartOffset,
      expectedEndOffset = expectedStartOffset + relativePath.length,
      expectedPath = path,
    )
  }

  @Test
  fun `should match an absolute path with coordinates`() {
    // given
    val path = createPathInProject("some/path/in/the/project")

    val line = "$TEST_LINE_PREFIX $path:12:37: blah blah blah\n"

    // when
    val result = filter.applyFilter(line, line.length)

    // then
    result.resultItems.size shouldBe 1

    val expectedStartOffset = TEST_LINE_PREFIX.length + 1
    val coordinatesLength = ":12:37".length
    result.resultItems[0].shouldHave(
      expectedStartOffset = expectedStartOffset,
      expectedEndOffset = expectedStartOffset + path.pathString.length + coordinatesLength,
      expectedPath = path,
      expectedLine = 11,
      expectedColumn = 36,
    )
  }

  @Test
  fun `should match a relative to project root path with coordinates`() {
    // given
    val relativePath = "some/path/in/the/project"
    val path = createPathInProject(relativePath)

    val line = "$TEST_LINE_PREFIX $relativePath:12:37: blah blah blah\n"

    // when
    val result = filter.applyFilter(line, line.length)

    // then
    result.resultItems.size shouldBe 1

    val expectedStartOffset = TEST_LINE_PREFIX.length + 1
    val coordinatesLength = ":12:37".length
    result.resultItems[0].shouldHave(
      expectedStartOffset = expectedStartOffset,
      expectedEndOffset = expectedStartOffset + relativePath.length + coordinatesLength,
      expectedPath = path,
      expectedLine = 11,
      expectedColumn = 36,
    )
  }

  @Test
  fun `should match a javac path with a line and without a column`() {
    // given
    val relativePath = "src/com/example/CalculatorTest.java"
    val path = createPathInProject(relativePath)

    val line = "$relativePath:10: error: not a statement\n"

    // when
    val result = filter.applyFilter(line, line.length)

    // then
    result.resultItems.size shouldBe 1
    result.resultItems[0].shouldHave(
      expectedStartOffset = 0,
      expectedEndOffset = "$relativePath:10".length,
      expectedPath = path,
      expectedLine = 9,
    )
  }

  @Test
  @EnabledOnOs(OS.WINDOWS)
  fun `should match a windows absolute path with a drive letter and coordinates`() {
    // given
    val path = createPathInProject("some/path/in/the/project")
    val windowsPath = path.pathString

    val line = "$TEST_LINE_PREFIX $windowsPath:12:37: blah blah blah\n"

    // when
    val result = filter.applyFilter(line, line.length)

    // then
    result.resultItems.size shouldBe 1

    val expectedStartOffset = TEST_LINE_PREFIX.length + 1
    val coordinatesLength = ":12:37".length
    result.resultItems[0].shouldHave(
      expectedStartOffset = expectedStartOffset,
      expectedEndOffset = expectedStartOffset + windowsPath.length + coordinatesLength,
      expectedPath = path,
      expectedLine = 11,
      expectedColumn = 36,
    )
  }

  @Test
  @EnabledOnOs(OS.WINDOWS)
  fun `should match a relative path with backslash separators`() {
    // given
    val relativePath = "some\\path\\in\\the\\project"
    val path = createPathInProject(relativePath)

    val line = "$TEST_LINE_PREFIX $relativePath blah blah blah\n"

    // when
    val result = filter.applyFilter(line, line.length)

    // then
    result.resultItems.size shouldBe 1

    val expectedStartOffset = TEST_LINE_PREFIX.length + 1
    result.resultItems[0].shouldHave(
      expectedStartOffset = expectedStartOffset,
      expectedEndOffset = expectedStartOffset + relativePath.length,
      expectedPath = path,
    )
  }

  @Test
  fun `should match a relative path in the project root`() {
    // given
    val relativePath = "some/path/in/the/project"
    val path = createPathInProject(relativePath)

    val line = "$TEST_LINE_PREFIX $relativePath:12:37: blah blah blah\n"

    // when
    val result = filter.applyFilter(line, line.length)

    // then
    result.resultItems.size shouldBe 1

    val expectedStartOffset = TEST_LINE_PREFIX.length + 1
    val coordinatesLength = ":12:37".length
    result.resultItems[0].shouldHave(
      expectedStartOffset = expectedStartOffset,
      expectedEndOffset = expectedStartOffset + relativePath.length + coordinatesLength,
      expectedPath = path,
      expectedLine = 11,
      expectedColumn = 36,
    )
  }

  @Test
  fun `should not match a relative path which does not exist in the project root`() {
    // given
    val path = "this/path/is/not/even/under/the/project/root"

    val line = "$TEST_LINE_PREFIX $path blah blah blah\n"

    // when
    val result = filter.applyFilter(line, line.length)

    // then
    result.resultItems.size shouldBe 0
  }

  @Test
  fun `should not match an absolute path which does not exist at all`() {
    // given
    val path = "/this/absolute/path/does/not/even/exist/at/all"

    val line = "$TEST_LINE_PREFIX $path blah blah blah\n"

    // when
    val result = filter.applyFilter(line, line.length)

    // then
    result.resultItems.size shouldBe 0
  }

  @Test
  fun `should not match a relative path in the project root (no slashes in the path)`() {
    // given
    val relativePath = "a_file_in_the_root_and_it_should_not_be_matched"
    createPathInProject(relativePath)

    val line = "$TEST_LINE_PREFIX $relativePath blah blah blah\n"

    // when
    val result = filter.applyFilter(line, line.length)

    // then
    result.resultItems.size shouldBe 0
  }

  @Test
  fun `should not match a single slash`() {
    // given

    val line = "$TEST_LINE_PREFIX / blah blah blah\n"

    // when
    val result = filter.applyFilter(line, line.length)

    // then
    result.resultItems.size shouldBe 0
  }

  @Test
  fun `should not match a bazel target`() {
    // given
    val relativePath = "some/path/in/the/project"
    createPathInProject(relativePath)

    val line = "$TEST_LINE_PREFIX //$relativePath:some_target blah blah blah\n"

    // when
    val result = filter.applyFilter(line, line.length)

    // then
    result.resultItems.size shouldBe 0
  }

  @Test
  fun `should not match a bazel target with a repository prefix`() {
    // given
    val relativePath = "some/path/in/the/project"
    createPathInProject(relativePath)

    val line = "$TEST_LINE_PREFIX @rules_jvm_external//$relativePath:some_target blah blah blah\n"

    // when
    val result = filter.applyFilter(line, line.length)

    // then
    result.resultItems.size shouldBe 0
  }

  @Test
  fun `should not match a UNC path`() {
    // given
    val line = "$TEST_LINE_PREFIX \\\\server\\share\\file blah blah blah\n"

    // when
    val result = filter.applyFilter(line, line.length)

    // then
    result.resultItems.size shouldBe 0
  }

  @Test
  fun `should match multiple paths in one line`() {
    // given
    val relativePath1 = "some/path/number/1/in/the/project"
    val path1 = createPathInProject(relativePath1)
    val path2 = createPathInProject("some/path/number/2/in/the/project")
    val path3 = createPathInProject("some/path/number/3/in/the/project")

    val line = "$TEST_LINE_PREFIX $path1:12:37: blah blah blah $path2 (37:12) blah blah $path3  blaaaaah\n"

    // when
    val result = filter.applyFilter(line, line.length)

    // then
    result.resultItems.size shouldBe 3

    val expectedStartOffset1 = TEST_LINE_PREFIX.length + 1
    val coordinatesLength1 = ":12:37".length
    val expectedEndOffset1 = expectedStartOffset1 + path1.pathString.length + coordinatesLength1
    result.resultItems[0].shouldHave(
      expectedStartOffset = expectedStartOffset1,
      expectedEndOffset = expectedEndOffset1,
      expectedPath = path1,
      expectedLine = 11,
      expectedColumn = 36,
    )

    val expectedStartOffset2 = expectedEndOffset1 + ": blah blah blah ".length
    val coordinatesLength2 = " (37:12)".length
    val expectedEndOffset2 = expectedStartOffset2 + path2.pathString.length + coordinatesLength2
    result.resultItems[1].shouldHave(
      expectedStartOffset = expectedStartOffset2,
      expectedEndOffset = expectedEndOffset2,
      expectedPath = path2,
      expectedLine = 36,
      expectedColumn = 11,
    )

    val expectedStartOffset3 = expectedEndOffset2 + " blah blah ".length
    result.resultItems[2].shouldHave(
      expectedStartOffset = expectedStartOffset3,
      expectedEndOffset = expectedStartOffset3 + path3.pathString.length,
      expectedPath = path3,
    )
  }

  @Test
  fun `should match path with coordinates in intellij format`() {
    // given
    val relativePath1 = "some/path/number/1/in/the/project"
    val path1 = createPathInProject(relativePath1)

    val coordinates = "(12:37)"
    val line = "$TEST_LINE_PREFIX $path1 $coordinates"

    // when
    val result = filter.applyFilter(line, line.length)

    // then
    result.resultItems.size shouldBe 1

    val expectedStartOffset = TEST_LINE_PREFIX.length + 1
    val expectedEndOffset = expectedStartOffset + path1.pathString.length + coordinates.length + 1
    result.resultItems[0].shouldHave(
      expectedStartOffset = expectedStartOffset,
      expectedEndOffset = expectedEndOffset,
      expectedPath = path1,
      expectedLine = 11,
      expectedColumn = 36,
    )
  }

  @Test
  fun `should not pollute VFS with paths in Bazel's output (BAZEL-3614)`() {
    // given
    val path = testBazel.workspaceRoot.resolve("bazel-bin/path/in/output").createDirectories()
    val bazelBin = VirtualFileManager.getInstance().refreshAndFindFileByNioPath(testBazel.workspaceRoot.resolve("bazel-bin"))!!

    val line = "$path\n"

    // when
    val result = filter.applyFilter(line, line.length)

    // then
    result.resultItems.size shouldBe 1
    PersistentFS.getInstance().wereChildrenAccessed(bazelBin) shouldBe false
  }

  private fun createPathInProject(relativePath: String): Path = testBazel.createDirectory(relativePath).toNioPath()

  private fun Filter.ResultItem.shouldHave(
    expectedStartOffset: Int,
    expectedEndOffset: Int,
    expectedPath: Path,
    expectedLine: Int = 0,
    expectedColumn: Int = 0,
  ) {
    highlightStartOffset shouldBe expectedStartOffset
    highlightEndOffset shouldBe expectedEndOffset

    val info = hyperlinkInfo as? OpenFileHyperlinkInfo
    // a virtual file path is always system-independent, so it cannot be compared to a path string directly on Windows
    info?.virtualFile?.toNioPath() shouldBe expectedPath
    runBlocking {
      readAction {
        info?.descriptor?.line shouldBe expectedLine
        info?.descriptor?.column shouldBe expectedColumn
      }
    }
  }
}
