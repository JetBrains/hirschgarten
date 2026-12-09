package org.jetbrains.bazel.ui.gutters

import com.intellij.execution.lineMarker.LineMarkerActionWrapper
import com.intellij.icons.AllIcons
import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.config.BazelPluginBundle
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.bazel.nameArgumentValue
import org.jetbrains.bazel.target.targetStorage
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.jetbrains.bazel.test.framework.testBazel
import org.jetbrains.bazel.test.framework.testproject.javaBinary
import org.jetbrains.bazel.test.framework.testproject.javaLibrary
import org.jetbrains.bazel.test.framework.testproject.sync
import org.jetbrains.bsp.protocol.id
import org.junit.jupiter.api.Test

@BazelTestApplication
class StarlarkRunLineMarkerContributorTest {
  private val myFixture by bazelCodeInsightFixture()
  private val contributor = StarlarkRunLineMarkerContributor()

  @Test
  fun `library target with dependent binary gets only build action and compile icon`() {
    val library = javaLibrary("//pkg:lib")
    val binary = javaBinary("//pkg:bin") { deps("//pkg:lib") }
    myFixture.testBazel.sync { targets(library, binary) }
    val buildFile = myFixture.addFileToProject(
      "pkg/BUILD",
      """
      java_library(
          name = "lib",
      )
      java_binary(
          name = "bin",
          deps = [":lib"],
      )
      """.trimIndent(),
    )

    val executableTargets = myFixture.project.targetStorage.getExecutableTargetsForTarget(library.id)
    executableTargets.shouldContainExactly(binary.id)

    val info = runReadActionBlocking {
      contributor.getInfo(ruleNameLeaf(buildFile, "lib"))
    }.shouldNotBeNull()

    info.icon shouldBe AllIcons.Actions.Compile
    val actions = info.actions.toList()
    actions shouldHaveSize 1
    actions.single().templateText shouldBe BazelPluginBundle.message("widget.build.target.popup.message")
  }

  @Test
  fun `executable target gets run actions and execute icon`() {
    val library = javaLibrary("//pkg:lib")
    val binary = javaBinary("//pkg:bin") { deps("//pkg:lib") }
    myFixture.testBazel.sync { targets(library, binary) }
    val buildFile = myFixture.addFileToProject(
      "pkg/BUILD",
      """
      java_library(
          name = "lib",
      )
      java_binary(
          name = "bin",
          deps = [":lib"],
      )
      """.trimIndent(),
    )

    val info = runReadActionBlocking {
      contributor.getInfo(ruleNameLeaf(buildFile, "bin"))
    }.shouldNotBeNull()

    info.icon shouldBe AllIcons.Actions.Execute
    val actions = info.actions.toList()
    actions.first().templateText shouldBe BazelPluginBundle.message("widget.build.target.popup.message")
    actions.any { it is LineMarkerActionWrapper } shouldBe true
  }

  private fun ruleNameLeaf(file: PsiFile, targetName: String): PsiElement {
    val call = PsiTreeUtil.findChildrenOfType(file, StarlarkCallExpression::class.java)
      .single { it.nameArgumentValue == targetName }
    return call.callee.firstChild.shouldNotBeNull()
  }
}
