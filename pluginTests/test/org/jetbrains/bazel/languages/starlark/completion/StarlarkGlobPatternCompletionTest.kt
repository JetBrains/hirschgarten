package org.jetbrains.bazel.languages.starlark.completion

import io.kotest.matchers.collections.shouldBeEmpty
import com.intellij.testFramework.runInEdtAndWait
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.jetbrains.bazel.test.framework.completeBasicLookupStrings
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** BAZEL-2207: the completion in a glob pattern offers the files and the directories of one level, not the targets. */
@BazelTestApplication
class StarlarkGlobPatternCompletionTest {
  private val myFixture by bazelCodeInsightFixture()

  @BeforeEach
  fun createFiles() {
    myFixture.addFileToProject("a.kt", "")
    myFixture.addFileToProject("src/Root.java", "")
    myFixture.addFileToProject("src/main/Main.java", "")
    myFixture.addFileToProject("sub/BUILD", "")
    myFixture.addFileToProject("sub/Sub.java", "")
  }

  private fun completeIn(glob: String): List<String> {
    myFixture.configureByText(
      "BUILD",
      """
      java_library(
          name = "lib",
          srcs = $glob,
      )
      """.trimIndent(),
    )
    return myFixture.completeBasicLookupStrings()
  }

  @Test
  fun `should complete the package level`() {
    completeIn("""glob(["<caret>"])""") shouldContainExactlyInAnyOrder listOf("\"a.kt\"", "\"src/\"", "\"MODULE.bazel\"")
  }

  @Test
  fun `should complete a nested level`() {
    completeIn("""glob(["src/<caret>"])""") shouldContainExactlyInAnyOrder listOf("\"src/Root.java\"", "\"src/main/\"")
  }

  @Test
  fun `should complete a level from a partial name`() {
    completeIn("""glob(["src/main/M<caret>"])""") shouldContainExactlyInAnyOrder listOf("\"src/main/Main.java\"")
  }

  @Test
  fun `should complete the include keyword argument`() {
    completeIn("""glob(include = ["src/<caret>"])""") shouldContainExactlyInAnyOrder listOf("\"src/Root.java\"", "\"src/main/\"")
  }

  @Test
  fun `should complete an exclude pattern`() {
    completeIn("""glob(["**/*.java"], exclude = ["src/<caret>"])""") shouldContainExactlyInAnyOrder
      listOf("\"src/Root.java\"", "\"src/main/\"")
  }

  @Test
  fun `should not complete a subpackage`() {
    completeIn("""glob(["sub/<caret>"])""").shouldBeEmpty()
  }

  @Test
  fun `should not complete after a wildcard directory`() {
    completeIn("""glob(["*/<caret>"])""").shouldBeEmpty()
  }

  @Test
  fun `should continue the completion after a directory`() {
    completeIn("""glob(["<caret>"])""")
    runInEdtAndWait { myFixture.lookup.currentItem = myFixture.lookupElements!!.single { it.lookupString == "\"src/\"" } }
    myFixture.type('\n')

    myFixture.checkResult(
      """
      java_library(
          name = "lib",
          srcs = glob(["src/<caret>"]),
      )
      """.trimIndent(),
    )
    myFixture.completeBasicLookupStrings() shouldContainExactlyInAnyOrder listOf("\"src/Root.java\"", "\"src/main/\"")
  }
}
