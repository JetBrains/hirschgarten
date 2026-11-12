package org.jetbrains.bazel.tests.combined

import com.intellij.driver.sdk.step
import com.intellij.driver.sdk.ui.components.common.codeEditor
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.common.mainToolbar
import com.intellij.driver.sdk.ui.components.common.toolwindows.debugToolWindow
import com.intellij.driver.sdk.ui.components.elements.popup
import com.intellij.driver.sdk.waitFor
import com.intellij.ide.starter.ide.IDETestContext
import com.intellij.tools.ide.performanceTesting.commands.setBreakpoint
import org.jetbrains.bazel.base.assertSyncedTargets
import org.jetbrains.bazel.base.execute
import org.jetbrains.bazel.base.openFile
import org.jetbrains.bazel.base.withBazelFeatureFlag
import org.jetbrains.bazel.data.BazelProjectConfigurer
import org.jetbrains.bazel.data.CLionBazelCases
import org.jetbrains.bazel.data.simpleBazelProject
import org.jetbrains.bazel.tests.run.selectRunConfiguration
import org.jetbrains.bazel.tests.ui.clickRunGutterOnLine
import org.jetbrains.bazel.tests.ui.waitForConsoleText
import org.jetbrains.bazel.tests.ui.waitForDebuggerPausedAt
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val CLION_ENABLED_FLAG = "bazel.clion.enable"

private const val MAIN_CPP = "src/main.cpp"
private const val MAIN_TARGET = "//src:main"
private const val MAIN_FUNCTION_LINE_INDEX = 10
private const val BREAKPOINT_LINE = 17
private const val EXPECTED_OUTPUT = "hello world"
private const val DEBUG_VARIABLE = "str"

private val SIMPLE_CPP_PROJECT = simpleBazelProject(
  path = "simpleCppTest",
  configureProject = { context ->
    BazelProjectConfigurer.configureProjectBeforeUse(context, createProjectView = false)
  },
)

/**
 * A CLion built from sources has no C++ backend, so `RESHARPER_HOST_BIN` must point to a backend build:
 *
 * bazel test //plugins/bazel/integrationTests:integrationTests_test --test_env=JB_TEST_FILTER=org.jetbrains.bazel.tests.combined.CLionCombinedTest --test_env=RESHARPER_HOST_BIN=<backend dir> --test_output=errors --nocache_test_results
 */
class CLionCombinedTest : IdeStarterCombinedBaseTest() {
  override fun createContext(): IDETestContext =
    createContext("simpleCppTest", CLionBazelCases.withProject(SIMPLE_CPP_PROJECT))
      .withBazelFeatureFlag(CLION_ENABLED_FLAG)

  @Test
  @Order(1)
  fun `sync imports the cc_binary target`() {
    withDriver(bgRun) {
      step("Check the synced targets") {
        execute { assertSyncedTargets(MAIN_TARGET) }
      }
    }
  }

  @Test
  @Order(2)
  fun `the main source file has no errors after code analysis`() {
    withDriver(bgRun) {
      ideFrame {
        openFile(MAIN_CPP)
        step("Check that $MAIN_CPP has no error highlights") {
          waitFor(
            message = "$MAIN_CPP has no error highlights",
            timeout = 1.minutes,
            getter = {
              codeEditor().getAllHighlights()
                .filter { it.getSeverity().getName() == "ERROR" }
                .map { it.getDescription() }
            },
            checker = { errors -> errors.isEmpty() },
          )
          takeScreenshot("cppMainHighlighting")
        }
      }
    }
  }

  @Test
  @Order(3)
  fun `the run gutter of main runs the binary and its console shows the output`() {
    withDriver(bgRun) {
      ideFrame {
        openFile(MAIN_CPP, waitForCodeAnalysis = false)
        step("Run $MAIN_TARGET from the run gutter of main") {
          clickRunGutterOnLine(MAIN_FUNCTION_LINE_INDEX)
          popup().waitOneContainsText("Run '$MAIN_TARGET'").click()
        }
        step("Check that the console shows '$EXPECTED_OUTPUT'") {
          waitForConsoleText(EXPECTED_OUTPUT)
          takeScreenshot("cppRunConsole")
        }
      }
    }
  }

  @Test
  @Order(4)
  fun `debugging the selected run configuration stops at the breakpoint and shows the local variables`() {
    withDriver(bgRun) {
      ideFrame {
        step("Select the run configuration $MAIN_TARGET") {
          selectRunConfiguration(targetText = MAIN_TARGET)
        }
        step("Set a breakpoint at $MAIN_CPP:$BREAKPOINT_LINE") {
          openFile(MAIN_CPP, waitForCodeAnalysis = false)
          execute { setBreakpoint(line = BREAKPOINT_LINE, relativePath = MAIN_CPP) }
        }
        step("Debug $MAIN_TARGET from the main toolbar") {
          x { byAccessibleName("Debug '$MAIN_TARGET'") }.click()
        }
        waitForDebuggerPausedAt("main.cpp:$BREAKPOINT_LINE")
        step("Check that the variables tree shows '$DEBUG_VARIABLE'") {
          waitFor(
            message = "The variables tree shows '$DEBUG_VARIABLE'",
            timeout = 30.seconds,
            getter = { debugToolWindow().variableTree.getAllTexts().map { it.text } },
            checker = { texts -> texts.any { it == DEBUG_VARIABLE || it.startsWith("$DEBUG_VARIABLE ") } },
          )
          takeScreenshot("cppDebugPausedAtBreakpoint")
        }
        step("Stop the debug session") {
          mainToolbar.stopButton.click()
          waitFor(message = "The main toolbar shows no Stop button", timeout = 1.minutes) {
            !mainToolbar.stopButton.present()
          }
        }
      }
    }
  }
}
