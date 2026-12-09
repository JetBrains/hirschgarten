package org.jetbrains.bazel.run

import com.intellij.execution.DefaultExecutionResult
import com.intellij.execution.RunManager
import com.intellij.execution.configurations.runConfigurationType
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.execution.runners.ProgramRunner
import com.intellij.execution.testframework.actions.AbstractRerunFailedTestsAction
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.application.EDT
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.common.timeoutRunBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.jetbrains.bazel.commons.BazelStatus
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.run.config.BazelRunConfiguration
import org.jetbrains.bazel.run.config.BazelRunConfigurationType
import org.jetbrains.bazel.run.state.HasRunWithBazel
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.testproject.buildServer
import org.jetbrains.bazel.test.framework.testproject.testBazelProjectFixture
import org.jetbrains.bazel.workspace.model.test.framework.BuildServerMock
import org.jetbrains.bsp.protocol.RunResult
import org.jetbrains.bsp.protocol.TaskGroupId
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

@BazelTestApplication
class BazelTestRestartActionsTest {
  private val testBazel by testBazelProjectFixture()

  @Test
  fun `jvm test execution result includes the rerun failed tests restart action`() {
    testBazel.buildServer(
      BuildServerMock(testResult = RunResult(taskId = TaskGroupId.EMPTY.task("test"), exitCode = 3, buildStatus = BazelStatus.SUCCESS)),
    )

    val restartActions = executeTestConfiguration("JvmTestHandlerProvider", "//app:jvm_test")

    assertEquals(
      1,
      restartActions.filterIsInstance<AbstractRerunFailedTestsAction>().size,
      "Expected a Rerun Failed Tests restart action, got $restartActions",
    )
  }

  @Test
  fun `go test execution result includes the rerun failed tests restart action`() {
    testBazel.buildServer(
      BuildServerMock(testResult = RunResult(taskId = TaskGroupId.EMPTY.task("test"), exitCode = 3, buildStatus = BazelStatus.SUCCESS)),
    )

    val restartActions = executeTestConfiguration("BazelGoTestHandlerProvider", "//app:go_test")

    assertEquals(
      1,
      restartActions.filterIsInstance<AbstractRerunFailedTestsAction>().size,
      "Expected a Rerun Failed Tests restart action, got $restartActions",
    )
  }

  private fun executeTestConfiguration(providerId: String, label: String): List<AnAction> = timeoutRunBlocking(timeout = 1.minutes) {
    val project = testBazel.project
    val settings = RunManager.getInstance(project)
      .createConfiguration(label, runConfigurationType<BazelRunConfigurationType>().configurationFactories.first())
    val configuration = settings.configuration as BazelRunConfiguration
    val provider = requireNotNull(RunHandlerProvider.findRunHandlerProvider(providerId)) {
      "RunHandlerProvider '$providerId' not found"
    }
    configuration.updateRunProvider(listOf(Label.parse(label)), provider)
    (configuration.handler?.state as? HasRunWithBazel)?.runWithBazel = true
    val executor = DefaultRunExecutor.getRunExecutorInstance()
    val runner = requireNotNull(ProgramRunner.getRunner(executor.id, configuration)) {
      "ProgramRunner not found for $providerId"
    }
    val environment = ExecutionEnvironmentBuilder.create(executor, configuration).runner(runner).build()
    val state = requireNotNull(environment.state) { "RunProfileState is null for $providerId" }
    val result = withContext(Dispatchers.EDT) {
      requireNotNull(state.execute(executor, runner)) { "ExecutionResult is null for $providerId" }
        .also { it.processHandler.startNotify() }
    }
    try {
      runInterruptible(Dispatchers.IO) {
        assertTrue(result.processHandler.waitFor(60_000), "$label did not terminate")
      }
      val defaultResult = assertIs<DefaultExecutionResult>(result)
      defaultResult.restartActions.toList()
    }
    finally {
      withContext(NonCancellable + Dispatchers.EDT) {
        result.executionConsole?.let(Disposer::dispose)
      }
    }
  }
}
