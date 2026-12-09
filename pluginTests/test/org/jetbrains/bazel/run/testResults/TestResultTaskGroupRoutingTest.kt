package org.jetbrains.bazel.run.testResults

import com.google.devtools.build.lib.buildeventstream.BuildEventStreamProtos
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.commons.BazelPathsResolver
import org.jetbrains.bazel.commons.constants.Constants
import org.jetbrains.bazel.server.bep.BepServer
import org.jetbrains.bazel.server.diagnostics.DiagnosticsService
import org.jetbrains.bazel.sync.workspace.targetKind.TargetKindService
import org.jetbrains.bazel.taskEvents.BazelTaskEventsService
import org.jetbrains.bazel.taskEvents.BazelTaskListener
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.testproject.bazelInfo
import org.jetbrains.bazel.test.framework.testproject.testBazelProjectFixture
import org.jetbrains.bazel.test.framework.testproject.workspaceRoot
import org.jetbrains.bsp.protocol.BazelInvocationContext
import org.jetbrains.bsp.protocol.BazelTaskEventsHandler
import org.jetbrains.bsp.protocol.TaskGroupId
import org.jetbrains.bsp.protocol.TaskId
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.writeText

@BazelTestApplication
class TestResultTaskGroupRoutingTest {
  private val testBazel by testBazelProjectFixture()

  private val javaTargetKind get() = TargetKindService.getInstance().findPredefinedRule("java_test")

  private class RecordingTaskEventsHandler(
    private val delegate: BazelTaskEventsHandler,
  ) : BazelTaskEventsHandler by delegate {
    val recordedTaskIds = mutableListOf<TaskId>()

    override fun onTestConsoleOutput(taskId: TaskId, text: String, isError: Boolean) {
      recordedTaskIds.add(taskId)
      delegate.onTestConsoleOutput(taskId, text, isError)
    }
  }

  private fun withRegisteredTestTree(
    taskGroupId: TaskGroupId,
    block: (handler: RecordingTaskEventsHandler, testTree: TestConsoleTree) -> Unit,
  ) {
    val taskEventsService = BazelTaskEventsService.getInstance(testBazel.project)
    val testTree = TestConsoleTree()
    val listener = object : BazelTaskListener {
      override fun onTestConsoleOutput(text: String, isError: Boolean) {
        testTree.process(text, isError)
      }
    }
    val handler = RecordingTaskEventsHandler(taskEventsService)
    taskEventsService.saveListener(taskGroupId, listener)
    try {
      block(handler, testTree)
    }
    finally {
      taskEventsService.removeListener(taskGroupId)
    }
  }

  @Test
  fun `routes standard test xml events to the listener of the passed task group`(@TempDir tempDir: Path) {
    val xmlFile = tempDir.resolve("standard.xml")
    xmlFile.writeText(STANDARD_TEST_XML)
    val taskGroupId = TaskGroupId("test-xml-standard-group")
    val taskId = taskGroupId.task("test")

    withRegisteredTestTree(taskGroupId) { handler, testTree ->
      val reported = TestXmlParser(handler).parseAndReport(taskId, xmlFile, javaTargetKind)

      reported shouldBe true
      handler.recordedTaskIds.shouldNotBeEmpty()
      handler.recordedTaskIds.map { it.taskGroupId }.distinct() shouldBe listOf(taskGroupId)
      testTree.nodes.map { it.name } shouldContainExactlyInAnyOrder listOf("com.example.MathTest", "testAdd", "testSub")
      testTree.nodes.filterNot { it.isSuite }.all { it.isPassed } shouldBe true
    }
  }

  @Test
  fun `routes fallback test xml events to the listener of the passed task group`(@TempDir tempDir: Path) {
    val xmlFile = tempDir.resolve("fallback.xml")
    xmlFile.writeText(
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <testsuites>
        <testsuite name="pkg/SimpleTest" tests="1" failures="0" errors="0">
          <testcase name="pkg/SimpleTest" status="run" duration="0" time="0" />
          <system-out>plain test output</system-out>
        </testsuite>
      </testsuites>
      """.trimIndent(),
    )
    val taskGroupId = TaskGroupId("test-xml-fallback-group")
    val taskId = taskGroupId.task("test")

    withRegisteredTestTree(taskGroupId) { handler, testTree ->
      val reported = TestXmlParser(handler).parseAndReport(taskId, xmlFile, null)

      reported shouldBe true
      handler.recordedTaskIds.shouldNotBeEmpty()
      handler.recordedTaskIds.map { it.taskGroupId }.distinct() shouldBe listOf(taskGroupId)
      testTree.nodes.map { it.name } shouldContainExactlyInAnyOrder listOf("pkg/SimpleTest", "SimpleTest")
      testTree.nodes.single { it.name == "SimpleTest" }.isPassed shouldBe true
    }
  }

  @Test
  fun `routes junit5 visual output test xml events to the listener of the passed task group`(@TempDir tempDir: Path) {
    val xmlFile = tempDir.resolve("junit5.xml")
    xmlFile.writeText(
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <testsuites>
        <testsuite name="src/test/kotlin/org/jetbrains/simple/TripleTest" tests="1" failures="0" errors="1">
          <testcase name="src/test/kotlin/org/jetbrains/simple/TripleTest" status="run" duration="0" time="0"><error message="exited with error code 1"></error></testcase>
          <system-out><![CDATA[Executing tests from //src/test/kotlin/org/jetbrains/simple:TripleTest
      -----------------------------------------------------------------------------

      ╷
      └─ JUnit Jupiter ✔
         └─ TripleTest ✔
            ├─ testFailure() ✘ This test always fails
            └─ testSuccess() ✔

      Test run finished after 53 ms]]></system-out>
        </testsuite>
      </testsuites>
      """.trimIndent(),
    )
    val taskGroupId = TaskGroupId("test-xml-junit5-group")
    val taskId = taskGroupId.task("test")

    withRegisteredTestTree(taskGroupId) { handler, testTree ->
      val reported = TestXmlParser(handler).parseAndReport(taskId, xmlFile, javaTargetKind)

      reported shouldBe true
      handler.recordedTaskIds.shouldNotBeEmpty()
      handler.recordedTaskIds.map { it.taskGroupId }.distinct() shouldBe listOf(taskGroupId)
      testTree.nodes.map { it.name } shouldContainExactlyInAnyOrder listOf("TripleTest", "testFailure()", "testSuccess()")
      testTree.nodes.single { it.name == "testFailure()" }.isDefect shouldBe true
      testTree.nodes.single { it.name == "testSuccess()" }.isPassed shouldBe true
    }
  }

  @Test
  fun `routes BepServer test result events to the listener of the parent task group`(@TempDir tempDir: Path) {
    val xmlFile = tempDir.resolve("test.xml")
    xmlFile.writeText(STANDARD_TEST_XML)
    val taskGroupId = TaskGroupId("bep-test-result-group")
    val parentId = taskGroupId.task("test")
    val label = "//app:math_test"

    withRegisteredTestTree(taskGroupId) { handler, testTree ->
      val server = BepServer(
        project = testBazel.project,
        taskEventsHandler = handler,
        diagnosticsService = DiagnosticsService(testBazel.workspaceRoot),
        parentId = parentId,
        bazelPathsResolver = BazelPathsResolver(testBazel.bazelInfo),
        context = BazelInvocationContext.BUILD,
      )

      val startedEvent = BuildEventStreamProtos.BuildEvent.newBuilder().apply {
        idBuilder.testResultBuilder.label = label
        started = startedBuilder.apply {
          uuid = "test-uuid"
          command = Constants.BAZEL_TEST_COMMAND
        }.build()
      }.build()
      server.handleBuildEventStreamProtosEvent(startedEvent)

      val testResultEvent = BuildEventStreamProtos.BuildEvent.newBuilder().apply {
        idBuilder.testResultBuilder.label = label
        testResult = testResultBuilder.apply {
          status = BuildEventStreamProtos.TestStatus.PASSED
          addTestActionOutput(
            BuildEventStreamProtos.File.newBuilder().apply {
              name = "test.xml"
              uri = xmlFile.toUri().toString()
            }.build(),
          )
        }.build()
      }.build()
      server.handleBuildEventStreamProtosEvent(testResultEvent)

      handler.recordedTaskIds.shouldNotBeEmpty()
      handler.recordedTaskIds.map { it.taskGroupId }.distinct() shouldBe listOf(taskGroupId)
      testTree.nodes.map { it.name } shouldContainExactlyInAnyOrder listOf("com.example.MathTest", "testAdd", "testSub")
    }
  }

  private companion object {
    val STANDARD_TEST_XML =
      """
      <?xml version="1.0" encoding="utf-8"?>
      <testsuites>
        <testsuite name="com.example.MathTest" tests="2" failures="0" errors="0" time="0.05" package="" id="0">
          <testcase classname="com.example.MathTest" name="testAdd" time="0.02" />
          <testcase classname="com.example.MathTest" name="testSub" time="0.03" />
          <system-out>suite stdout</system-out>
          <system-err>suite stderr</system-err>
        </testsuite>
      </testsuites>
      """.trimIndent()
  }
}
