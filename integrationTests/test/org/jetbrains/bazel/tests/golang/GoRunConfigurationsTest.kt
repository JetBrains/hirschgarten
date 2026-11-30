package org.jetbrains.bazel.tests.golang

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.step
import com.intellij.driver.sdk.ui.components.UiComponent.Companion.waitFound
import com.intellij.driver.sdk.ui.components.common.IdeaFrameUI
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.common.toolwindows.debugToolWindow
import com.intellij.driver.sdk.ui.components.elements.button
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.components.elements.popup
import com.intellij.ide.starter.ide.IDETestContext
import com.intellij.tools.ide.performanceTesting.commands.openFile
import com.intellij.tools.ide.performanceTesting.commands.removeAllBreakpoints
import com.intellij.tools.ide.performanceTesting.commands.runConfiguration
import com.intellij.tools.ide.performanceTesting.commands.setBreakpoint
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.base.execute
import org.jetbrains.bazel.data.BazelProjectConfigurer
import org.jetbrains.bazel.data.GoLandBazelCases
import org.jetbrains.bazel.data.simpleBazelProject
import org.jetbrains.bazel.tests.combined.IdeStarterCombinedBaseTest
import org.jetbrains.bazel.tests.run.selectRunConfiguration
import org.jetbrains.bazel.tests.ui.clickRunGutterOnLine
import org.jetbrains.bazel.tests.ui.clickTestGutterOnLine
import org.jetbrains.bazel.tests.ui.consoleView
import org.jetbrains.bazel.tests.ui.verifyAvailableRunGutterActions
import org.jetbrains.bazel.tests.ui.verifyTestStatus
import org.jetbrains.bazel.tests.ui.waitForDebuggerPausedAt
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val GO_RUN_CONFIGURATIONS_PROJECT = simpleBazelProject(
  path = "goRunConfigurationsTest",
  configureProject = { context ->
    BazelProjectConfigurer.configureProjectBeforeUse(
      context,
      createProjectView = false,
    )
  },
)

internal class GoRunConfigurationsTest : IdeStarterCombinedBaseTest() {
  override fun createContext(): IDETestContext =
    createContext("goRunConfigurationsTest", GoLandBazelCases.withProject(GO_RUN_CONFIGURATIONS_PROJECT))

  @Test
  @Order(1)
  fun `debugging main_binary has correct program arguments, env vars and Bazel flags`() {
    withDriver(bgRun) {
      ideFrame {
        step("Select //:main_binary configuration") {
          selectRunConfiguration(targetText = "//:main_binary")
        }

        step("Run with debug") { x { byAccessibleName("Debug '//:main_binary'") }.click() }

        acceptDebugInfoDialog()

        step("Wait for run config to finish") {
          consoleView.waitFound(timeout = 3.minutes)
          consoleView.waitContainsText("Execution finished", timeout = 3.minutes)
        }

        step("Check that env vars and program arguments are passed") {
          consoleView.waitContainsText("Program arguments: [example_arg=example_value another_arg=another_value]", timeout = 5.seconds)
          consoleView.waitContainsText("Environment variable EXAMPLE_ENV: EXAMPLE_VALUE", timeout = 5.seconds)
        }

        step("Check that debug_flags and the run configuration Bazel params override the flags in this order") {
          consoleView.waitContainsText("Flag precedence: a=debug_flags b=run_configuration", timeout = 5.seconds)
        }

        step("Check that the rebuild uses --compilation_mode=dbg") {
          consoleView.waitContainsText("Compilation mode: dbg", timeout = 5.seconds)
        }
      }
    }
  }

  @Test
  @Order(2)
  fun `run gutters run only the selected Go test and show it in the results tree`() {
    withDriver(bgRun) {
      ideFrame {
        step("Open lib/lib_test.go") {
          execute { openFile("lib/lib_test.go") }
        }

        step("Run tests in package via its run gutter and check results") {
          clickRunGutterOnLine(0)
          verifyAvailableRunGutterActions(listOf("Run '//lib:lib_test'", "Debug '//lib:lib_test'", "Run '//lib:lib_test' with Coverage"))
          popup().waitOneText("Run '//lib:lib_test'").click()
          verifyTestStatus(
            expectedStatus = listOf("2 tests passed"),
            expectedTree = listOf("goruntest/lib", "TestAdd", "TestSubtract")
          )
          takeScreenshot("goRunPackageGutterResults")
          // Check that the run configuration is reused instead of creating "Run '//lib:lib_test' (1)"
          clickRunGutterOnLine(0)
          verifyAvailableRunGutterActions(listOf("Run '//lib:lib_test'", "Debug '//lib:lib_test'", "Run '//lib:lib_test' with Coverage"))
          popup().close()
        }

        step("Run TestAdd via its run gutter and check results") {
          clickRunGutterOnLine(4)
          verifyAvailableRunGutterActions(
            listOf(
              "Run '//lib:lib_test (TestAdd)'",
              "Debug '//lib:lib_test (TestAdd)'",
              "Run '//lib:lib_test (TestAdd)' with Coverage",
            ),
          )
          popup().waitOneText("Run '//lib:lib_test (TestAdd)'").click()
          verifyTestStatus(expectedStatus = listOf("1 test passed"), expectedTree = listOf("goruntest/lib.TestAdd"))
          takeScreenshot("goRunTestAddGutterResults")
        }

        step("Run TestSubtract via its run gutter and check results") {
          clickTestGutterOnLine(10)
          verifyTestStatus(expectedStatus = listOf("1 test passed"), expectedTree = listOf("goruntest/lib.TestSubtract"))
          takeScreenshot("goRunTestSubtractGutterResults")
        }
      }
    }
  }

  @Test
  @Order(4)
  fun `debug gutters stop at breakpoints and debug only the selected tests`() {
    withDriver(bgRun) {
      ideFrame {
        step("Open lib/lib_test.go") {
          execute { openFile("lib/lib_test.go") }
        }
        testDebuggingSingleFunction(name = "TestAdd", gutterLine = 4)
        testDebuggingSingleFunction(name = "TestSubtract", gutterLine = 10)
        step("Set all breaking points") {
          execute { setBreakpoint(line = 6, relativePath = "lib/lib_test.go") }
          execute { setBreakpoint(line = 12, relativePath = "lib/lib_test.go") }
        }
        step("Debug tests in package via its run gutter") {
          clickRunGutterOnLine(0)
          popup().waitOneContainsText("Debug '//lib:lib_test'").click()
        }
        step("Debugger stops at all breakpoints") {
          repeat(2) { i ->
            waitForDebuggerPausedAt("TestAdd", "TestSubtract")
            takeScreenshot("goDebugPausedAt$i")
            debugToolWindow().resumeButton.click()
          }
        }
        step("Verify results") {
          verifyTestStatus(
            expectedStatus = listOf("2 tests passed"),
            expectedTree = listOf("TestAdd", "TestSubtract")
          )
        }
      }
    }
  }

  @Test
  @Order(3)
  fun `Rerun Failed Tests action works`() {
    withDriver(bgRun) {
      ideFrame {
        step("Run all tests in //failing:failing_test") {
          execute {
            openFile("lib/lib_test.go")
            runConfiguration("//failing:failing_test", failureExpected = true)
          }
        }
        verifyTestStatus(
          listOf("2 tests failed,", " 1 passed"),
          setOf("goruntest/failing", "TestPasses", "TestFails", "TestAnotherFails"),
        )
        x { byAccessibleName("Rerun Failed Tests") }.click()
        verifyTestStatus(
          listOf("2 tests failed"),
          setOf("goruntest/failing", "TestFails", "TestAnotherFails"),
        )
      }
    }
  }

  private fun Driver.testDebuggingSingleFunction(
    name: String,
    gutterLine: Int,
    breakpointLine: Int = gutterLine + 2
  ) = ideFrame {
    step("Set breakpoint inside $name") {
      execute { setBreakpoint(line = breakpointLine, relativePath = "lib/lib_test.go") }
    }
    step("Debug $name via its run gutter") {
      clickRunGutterOnLine(gutterLine)
      popup().waitOneContainsText("Debug '//lib:lib_test ($name)'").click()
    }
    step("Debugger stops at the breakpoint inside $name and resumes") {
      waitForDebuggerPausedAt(name)
      takeScreenshot("goDebug${name}PausedAtBreakpoint")
      debugToolWindow().resumeButton.click()
    }
    step("Only $name was debugged and it is shown in the results tree") {
      verifyTestStatus(expectedStatus = listOf("1 test passed"), expectedTree = listOf(name))
      takeScreenshot("goDebug${name}Results")
    }
    execute { removeAllBreakpoints() }
  }
}

@ApiStatus.Internal
fun IdeaFrameUI.acceptDebugInfoDialog() {
  step("Set the compilation mode to dbg in the debug info dialog") {
    dialog(title = "No Debug Info") {
      waitFound(timeout = 3.minutes)
      button("Set Compilation Mode to dbg").click()
    }
  }
}
