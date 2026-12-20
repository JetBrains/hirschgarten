package org.jetbrains.bazel.tests.golang

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.getOpenProjects
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.step
import com.intellij.driver.sdk.ui.components.UiComponent.Companion.waitFound
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.common.nonModalWelcomeScreen
import com.intellij.driver.sdk.ui.components.common.welcomeScreen
import com.intellij.driver.sdk.ui.should
import com.intellij.driver.sdk.wait
import com.intellij.driver.sdk.waitFor
import com.intellij.ide.starter.driver.execute
import com.intellij.ide.starter.ide.IDETestContext
import com.intellij.ide.starter.models.TestCase
import com.intellij.tools.ide.performanceTesting.commands.checkOnRedCode
import com.intellij.tools.ide.performanceTesting.commands.openFile
import com.intellij.tools.ide.performanceTesting.commands.takeScreenshot
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.config.BazelFeatureFlags
import org.jetbrains.bazel.data.BazelProjectConfigurer
import org.jetbrains.bazel.data.GoLandBazelCases
import org.jetbrains.bazel.data.GoPluginBazelCases
import org.jetbrains.bazel.data.simpleBazelProject
import org.jetbrains.bazel.base.bazelClean
import org.jetbrains.bazel.base.navigateToFile
import org.jetbrains.bazel.base.withBazelFeatureFlag
import org.jetbrains.bazel.tests.combined.IdeStarterCombinedBaseTest
import org.jetbrains.bazel.tests.sync.verifyNoSyncOnReopen
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val FILES_TO_CHECK_FOR_RED_CODE =
  listOf(
    "testa/testa.go",
    "testa/src.go",
    "testb/src.go",
    "testb/testb.go",
    "testb/testb_test.go",
  )

private const val GO_LINTER_PLUGIN_ID = "com.ypwang.plugin.go-linter"

private const val GOLAND_SYNC_PROJECT_NAME = "with_go_source"

private val GOLAND_SYNC_PROJECT = simpleBazelProject(
  path = GOLAND_SYNC_PROJECT_NAME,
  configureProject = { context ->
    BazelProjectConfigurer.configureProjectBeforeUse(
      context,
      createProjectView = false,
    )
  },
)

@Suppress("JUnitTestCaseWithNoTests")
class GolandSyncTest {
  @Nested
  inner class GoLand : GolandSyncBaseTest(
    "golandSync",
    GoLandBazelCases.withProject(GOLAND_SYNC_PROJECT),
    usesGoLandWelcomeScreen = true,
  )

  @Nested
  inner class GoPlugin : GolandSyncBaseTest(
    "goPluginSync",
    GoPluginBazelCases.withProject(GOLAND_SYNC_PROJECT),
    usesGoLandWelcomeScreen = false,
  )
}

abstract class GolandSyncBaseTest(
  private val projectName: String,
  private val case: TestCase<*>,
  private val usesGoLandWelcomeScreen: Boolean,
) : IdeStarterCombinedBaseTest() {
  override fun createContext(): IDETestContext =
    createContext(projectName, case)
      .withDisabledPlugins(setOf(GO_LINTER_PLUGIN_ID))
      .withBazelFeatureFlag(BazelFeatureFlags.BUILD_PROJECT_ON_SYNC)
      .applyVMOptionsPatch {
        if (!usesGoLandWelcomeScreen) {
          addSystemProperty("idea.welcome.screen.non.modal.enabled", "false")
        }
      }

  @Test
  @Order(1)
  fun `reopen without resync`() {
    withDriver(bgRun) {
      step("Close project") {
        invokeAction("CloseProject")
        takeScreenshot("afterClosingProject")
      }

      step("Reopen project from welcome screen") {
        if (usesGoLandWelcomeScreen) {
          nonModalWelcomeScreen {
            // The action buttons appear asynchronously above the tree and move its rows down.
            openProjectButton.waitFound()
            recentProjectsTree.should("'$GOLAND_SYNC_PROJECT_NAME' is in Recent Projects") { pathExists(GOLAND_SYNC_PROJECT_NAME) }
            clickRecentProject(GOLAND_SYNC_PROJECT_NAME)
          }
        }
        else {
          welcomeScreen { clickRecentProject(GOLAND_SYNC_PROJECT_NAME) }
        }
        takeScreenshot("afterClickingRecentProject")
        waitFor("'$GOLAND_SYNC_PROJECT_NAME' is reopened", timeout = 1.minutes) {
          getOpenProjects().singleOrNull()?.getName() == GOLAND_SYNC_PROJECT_NAME
        }
      }

      verifyNoSyncOnReopen()
    }
  }

  @Test
  @Order(Int.MAX_VALUE)  // because of bazel clean
  fun `check basic Go support functionality`() {
    withDriver(bgRun) {
      ideFrame {
        step("Open a source file and navigate from a trivial code reference to another source file in the workspace") {
          execute { it.openFile("testa/testa.go") }
          execute { it.navigateToFile(4, 11, "src.go", 7, 6) }
          takeScreenshot("navigateFromCodeReferenceToAnotherSourceFileInWorkspace")
        }

        step("Open a source file and navigate from a code reference to a generated source file outside the workspace") {
          execute { it.openFile("testa/testa.go") }
          execute { it.navigateToFile(5, 11, "gen.go", 7, 6) }
          takeScreenshot("navigateFromCodeReferenceToGeneratedSourceFileOutsideWorkspace")
        }

        step("Open a source file and navigate from the import reference to a BUILD file in the workspace") {
          execute { it.openFile("testa/src.go") }
          execute { it.navigateToFile(4, 64, "BUILD.bazel", 6, 12) }
          takeScreenshot("navigateFromImportReferenceToBuildFileInWorkspace")
        }

        step("Open a source file and navigate from the import reference to a BUILD file outside of the workspace") {
          execute { it.openFile("testb/testb_test.go") }
          execute { it.navigateToFile(6, 36, "BUILD.bazel", 4, 12) }
          takeScreenshot("navigateFromImportReferenceToBuildFileOutsideWorkspace")
        }

        step("Open a source file and navigate from the import reference to a source file outside of the workspace") {
          execute { it.openFile("testb/testb_test.go") }
          execute { it.navigateToFile(18, 10, "assertions.go", 813, 6) }
          takeScreenshot("navigateFromImportReferenceToBuildFileOutsideWorkspace")
        }

        fun checkRedCode() {
          FILES_TO_CHECK_FOR_RED_CODE.forEach {
            step("Check for red code in file $it") {
              checkForRedCodeInFile(it)
              wait(1.seconds)
              val goSupportDisabledTexts = getAllTexts().map { uiText -> uiText.text }.filter { "Go support is disabled" in it }
              goSupportDisabledTexts shouldBe emptyList()
            }
          }
        }
        checkRedCode()
        bazelClean()
        checkRedCode()
      }
    }
  }

  fun Driver.checkForRedCodeInFile(relativePath: String) =
    execute {
      it
        .openFile(relativePath)
        .takeScreenshot("fromFile_${relativePath.replace("/", "").replace(".", "")}")
        .checkOnRedCode()
    }

  private fun IDETestContext.withDisabledPlugins(pluginIds: Set<String>): IDETestContext =
    also { pluginConfigurator.disablePlugins(pluginIds) }
}
