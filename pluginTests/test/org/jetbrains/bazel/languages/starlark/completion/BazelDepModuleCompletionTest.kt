package org.jetbrains.bazel.languages.starlark.completion

import com.intellij.openapi.project.Project
import com.intellij.testFramework.ExtensionTestUtil
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import org.jetbrains.bazel.languages.starlark.bazel.bzlmod.BazelModuleResolver
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.jetbrains.bazel.test.framework.completeBasicLookupStrings
import org.jetbrains.bazel.test.framework.testBazel
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@BazelTestApplication
class BazelDepModuleCompletionTest {
  private val myFixture by bazelCodeInsightFixture()

  @BeforeEach
  fun beforeEach() {
    ExtensionTestUtil.maskExtensions(BazelModuleResolver.EP_NAME, listOf(provider), myFixture.testBazel.disposable)
  }

  private val provider =
    object : BazelModuleResolver {
      override val id = "test_id"
      override val name = "test_name"

      override suspend fun getModuleNames(project: Project): List<String> = listOf("module_name")

      override suspend fun getModuleVersions(project: Project, moduleName: String): List<String> {
        if (moduleName == "module_name") {
          return listOf("1.0.0", "0.1.0")
        } else {
          return emptyList()
        }
      }

      override suspend fun refreshModuleNames(project: Project) {}
    }

  @Test
  fun `should suggest module name in bazel_dep name attribute`() {
    myFixture.configureByText(
      "BUILD",
      """
      bazel_dep(
        name = "<caret>",
      )
      """.trimMargin(),
    )

    val lookups = myFixture.completeBasicLookupStrings()

    lookups.shouldContain("\"module_name\"")
  }

  @Test
  fun `should suggest module versions in bazel_dep version attribute`() {
    myFixture.configureByText(
      "BUILD",
      """
      bazel_dep(
        name = "module_name",
        version = "<caret>",
      )
      """.trimMargin(),
    )

    val lookups = myFixture.completeBasicLookupStrings()

    lookups.shouldContainExactly(listOf("\"1.0.0\"", "\"0.1.0\""))
  }

  @Test
  fun `should suggest module versions when the module name has single quotes`() {
    myFixture.configureByText(
      "BUILD",
      """
      bazel_dep(
        name = 'module_name',
        version = "<caret>",
      )
      """.trimMargin(),
    )

    val lookups = myFixture.completeBasicLookupStrings()

    lookups.shouldContainExactly(listOf("\"1.0.0\"", "\"0.1.0\""))
  }

  @Test
  fun `should not suggest any version in bazel_dep version attribute if module name is incorrect`() {
    myFixture.configureByText(
      "BUILD",
      """
      bazel_dep(
        name = "other_module_name",
        version = "<caret>",
      )
      """.trimMargin(),
    )

    val lookups = myFixture.completeBasicLookupStrings()

    lookups.shouldBeEmpty()
  }
}
