package org.jetbrains.bazel.bazelrunner

import com.intellij.testFramework.common.timeoutRunBlocking
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.languages.projectview.ProjectView
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.testproject.finishedProcess
import org.jetbrains.bsp.protocol.BazelTaskEventsHandler
import org.jetbrains.bsp.protocol.CachedTestLog
import org.jetbrains.bsp.protocol.CoverageReport
import org.jetbrains.bsp.protocol.LogMessageParams
import org.jetbrains.bsp.protocol.MessageType
import org.jetbrains.bsp.protocol.PublishDiagnosticsParams
import org.jetbrains.bsp.protocol.TaskFinishParams
import org.jetbrains.bsp.protocol.TaskGroupId
import org.jetbrains.bsp.protocol.TaskStartParams
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.Path

@BazelTestApplication
class BazelRunAndTestStdoutTest {
  private class LogCapturingTaskEventsHandler : BazelTaskEventsHandler {
    private val messages = CopyOnWriteArrayList<LogMessageParams>()

    fun processOutputMessages(): List<String> = messages.filter { it.type == MessageType.LOG }.map { it.message }

    override fun onBuildTaskStart(params: TaskStartParams) {}

    override fun onBuildTaskFinish(params: TaskFinishParams) {}

    override fun onBuildLogMessage(params: LogMessageParams) {
      messages.add(params)
    }

    override fun onBuildPublishDiagnostics(params: PublishDiagnosticsParams) {}

    override fun onPublishCoverageReport(report: CoverageReport) {}

    override fun onCachedTestLog(testLog: CachedTestLog) {}
  }

  private fun createRunner(
    handler: BazelTaskEventsHandler,
    onLaunch: (BazelCommandExecutionDescriptor) -> Process,
  ): BazelRunner =
    BazelRunner(
      taskEventsHandler = handler,
      workspaceRoot = Path("workspaceRoot"),
      bazelProcessLauncher = object : BazelProcessLauncher {
        override fun launchProcess(executionDescriptor: BazelCommandExecutionDescriptor): Process = onLaunch(executionDescriptor)
      },
      bazelBinary = Path("bazel"),
    )

  @Test
  fun `bazel run forwards process stdout to the task log handler`(): Unit = timeoutRunBlocking {
    val handler = LogCapturingTaskEventsHandler()
    var descriptor: BazelCommandExecutionDescriptor? = null
    val runner = createRunner(handler) {
      descriptor = it
      finishedProcess(stdout = "2 + 2 = 4\n")
    }
    val command = runner.buildBazelCommand(ProjectView.EMPTY) {
      run(Label.parse("//app:main"))
    }
    val taskId = TaskGroupId("bazel-run-stdout").task("run")

    val result = runner.runBazelCommand(command, taskId).waitAndGetResult()

    result.exitCode shouldBe 0
    descriptor?.redirectErrorStream shouldBe true
    handler.processOutputMessages() shouldContainExactly listOf("2 + 2 = 4\n")
  }

  @Test
  fun `bazel test forwards process stdout to the task log handler`(): Unit = timeoutRunBlocking {
    val handler = LogCapturingTaskEventsHandler()
    var descriptor: BazelCommandExecutionDescriptor? = null
    val testEventLine = "##teamcity[testStarted name='testAdd']\n"
    val runner = createRunner(handler) {
      descriptor = it
      finishedProcess(stdout = testEventLine)
    }
    val command = runner.buildBazelCommand(ProjectView.EMPTY) {
      test {
        targets.add(Label.parse("//app:main_test"))
      }
    }
    val taskId = TaskGroupId("bazel-test-stdout").task("test")

    val result = runner.runBazelCommand(command, taskId).waitAndGetResult()

    result.exitCode shouldBe 0
    descriptor?.redirectErrorStream shouldBe true
    handler.processOutputMessages() shouldContainExactly listOf(testEventLine)
  }

  @Test
  fun `bazel query keeps machine-readable stdout out of the task log handler while forwarding stderr`(): Unit = timeoutRunBlocking {
    val handler = LogCapturingTaskEventsHandler()
    var descriptor: BazelCommandExecutionDescriptor? = null
    val runner = createRunner(handler) {
      descriptor = it
      finishedProcess(stdout = "//app:main\n", stderr = "Loading: 1 packages loaded\n")
    }
    val command = runner.buildBazelCommand(ProjectView.EMPTY) {
      query {
        targets.add(Label.parse("//app:main"))
      }
    }
    val taskId = TaskGroupId("bazel-query-stdout").task("query")

    val result = runner.runBazelCommand(command, taskId).waitAndGetResult()

    result.exitCode shouldBe 0
    descriptor?.redirectErrorStream shouldBe false
    result.stdoutLines shouldContain "//app:main"
    handler.processOutputMessages() shouldContainExactly listOf("Loading: 1 packages loaded\n")
  }
}
