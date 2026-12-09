package org.jetbrains.bazel.languages.starlark.references

import com.intellij.codeInsight.navigation.impl.NavigationActionResult
import com.intellij.codeInsight.navigation.impl.gotoDeclaration
import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.platform.backend.navigation.impl.SourceNavigationRequest
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.jetbrains.bazel.languages.starlark.bazel.BazelGlobalFunctions
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.jetbrains.bazel.test.framework.testBazel
import org.jetbrains.bazel.test.framework.testproject.sync
import org.junit.jupiter.api.Test

@BazelTestApplication
class StarlarkGlobalFunctionNavigationTest {
  private val myFixture by bazelCodeInsightFixture()

  @Test
  fun `go to declaration on loaded global rule in BUILD navigates to local bzl definition`() {
    val bzlContent =
      """
      def java_library(name):
          pass
      """.trimIndent()
    val bzlFile = myFixture.addFileToProject("java_library.bzl", bzlContent)
    myFixture.configureByText(
      "BUILD",
      """
      load(":java_library.bzl", "java_library")

      java_<caret>library(
          name = "hello",
      )
      """.trimIndent(),
    )

    val request = resolveGotoDeclarationRequest()

    request.file shouldBe bzlFile.virtualFile
    request.offsetMarker?.startOffset shouldBe bzlContent.indexOf("java_library")
  }

  @Test
  fun `go to declaration on global rule loaded from external repo navigates to bzl definition`() {
    val bzlContent =
      """
      def java_library(name):
          pass
      """.trimIndent()
    myFixture.addFileToProject("external_rules_java/java/BUILD", "")
    val bzlFile = myFixture.addFileToProject("external_rules_java/java/java_library.bzl", bzlContent)
    myFixture.testBazel.sync {
      repositories {
        local("rules_java+", "external_rules_java", apparentName = "rules_java")
      }
    }
    myFixture.configureByText(
      "BUILD",
      """
      load("@rules_java//java:java_library.bzl", "java_library")

      java_<caret>library(
          name = "hello",
      )
      """.trimIndent(),
    )

    val request = resolveGotoDeclarationRequest()

    request.file shouldBe bzlFile.virtualFile
    request.offsetMarker?.startOffset shouldBe bzlContent.indexOf("java_library")
  }

  private fun resolveGotoDeclarationRequest(): SourceNavigationRequest {
    runReadActionBlocking {
      BazelGlobalFunctions.by("java_library", myFixture.file)
    }.shouldNotBeNull()

    val request = runReadActionBlocking {
      val result = gotoDeclaration(myFixture.file, myFixture.caretOffset)?.result()
      val singleTarget = result.shouldBeInstanceOf<NavigationActionResult.SingleTarget>()
      singleTarget.requestor.navigationRequest()
    }
    return request.shouldBeInstanceOf<SourceNavigationRequest>()
  }
}
