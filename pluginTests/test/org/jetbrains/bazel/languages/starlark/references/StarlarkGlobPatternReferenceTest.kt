package org.jetbrains.bazel.languages.starlark.references

import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.psi.PsiFileSystemItem
import com.intellij.psi.PsiPolyVariantReference
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.types.shouldBeInstanceOf
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** BAZEL-2207: a glob pattern is no label, and it resolves to the files that it matches. */
@BazelTestApplication
class StarlarkGlobPatternReferenceTest {
  private val myFixture by bazelCodeInsightFixture()

  @BeforeEach
  fun createFiles() {
    myFixture.addFileToProject("a.kt", "")
    myFixture.addFileToProject("src/Root.java", "")
    myFixture.addFileToProject("src/main/Main.java", "")
    myFixture.addFileToProject("src/main/Main.kt", "")
    myFixture.addFileToProject("sub/BUILD", "")
    myFixture.addFileToProject("sub/Sub.java", "")
  }

  private fun resolveAtCaret(glob: String): List<String> {
    myFixture.configureByText("BUILD", "java_library(name = \"lib\", srcs = $glob)")
    return runReadActionBlocking {
      val reference = myFixture.getReferenceAtCaretPositionWithAssertion()
      reference.shouldBeInstanceOf<StarlarkGlobPatternReference>()
      (reference as PsiPolyVariantReference).multiResolve(false).map {
        val file = (it.element as PsiFileSystemItem).virtualFile
        file.path.removePrefix(myFixture.file.virtualFile.parent.path + "/")
      }
    }
  }

  @Test
  fun `should resolve an include pattern to the files of the package`() {
    resolveAtCaret("""glob(["**/*<caret>.java"])""") shouldContainExactlyInAnyOrder listOf("src/Root.java", "src/main/Main.java")
  }

  @Test
  fun `should resolve a pattern without wildcard to one file`() {
    resolveAtCaret("""glob(include = ["src/main/Main<caret>.kt"])""") shouldContainExactlyInAnyOrder listOf("src/main/Main.kt")
  }

  @Test
  fun `should resolve an include pattern with the excludes`() {
    resolveAtCaret("""glob(["src/main/*<caret>"], exclude = ["**/*.kt"])""") shouldContainExactlyInAnyOrder listOf("src/main/Main.java")
  }

  @Test
  fun `should resolve an include pattern with the positional excludes`() {
    resolveAtCaret("""glob(["**/*<caret>.java"], ["src/*"])""") shouldContainExactlyInAnyOrder listOf("src/main/Main.java")
  }

  @Test
  fun `should resolve an exclude pattern to the files that it matches`() {
    resolveAtCaret("""glob(["src/main/*.java"], exclude = ["**/*<caret>.kt", "**/*.py"])""") shouldContainExactlyInAnyOrder
      listOf("a.kt", "src/main/Main.kt")
  }

  @Test
  fun `should resolve a positional exclude pattern to the files that it matches`() {
    resolveAtCaret("""glob(["*.kt"], ["src/*<caret>"])""") shouldContainExactlyInAnyOrder listOf("src/Root.java")
  }

  @Test
  fun `should not resolve an exclude pattern to a subpackage file`() {
    resolveAtCaret("""glob(["*.kt"], exclude = ["sub/*<caret>"])""").shouldBeEmpty()
  }

  @Test
  fun `should not resolve a pattern to a subpackage file`() {
    resolveAtCaret("""glob(["sub/*<caret>.java"])""").shouldBeEmpty()
  }

  @Test
  fun `should not resolve a malformed pattern`() {
    resolveAtCaret("""glob(["../*<caret>.java"])""").shouldBeEmpty()
  }
}
