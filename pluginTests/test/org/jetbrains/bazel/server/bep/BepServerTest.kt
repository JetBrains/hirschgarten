package org.jetbrains.bazel.server.bep

import com.google.devtools.build.lib.buildeventstream.BuildEventStreamProtos
import com.google.devtools.build.v1.BuildEvent
import com.google.protobuf.Any
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.commons.BazelPathsResolver
import org.jetbrains.bazel.commons.constants.Constants
import org.jetbrains.bazel.run.testResults.TestConsoleTree
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.testproject.bazelInfo
import org.jetbrains.bazel.test.framework.testproject.testBazelProjectFixture
import org.jetbrains.bsp.protocol.BazelTaskEventsHandler
import org.jetbrains.bsp.protocol.CoverageReport
import org.jetbrains.bsp.protocol.LogMessageParams
import org.jetbrains.bsp.protocol.TaskFinishParams
import org.jetbrains.bsp.protocol.TaskGroupId
import org.jetbrains.bsp.protocol.TaskId
import org.jetbrains.bsp.protocol.TaskStartParams
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files

@BazelTestApplication
class BepServerTest {
  private val testBazel by testBazelProjectFixture()

  private class MockBuildTaskEventsHandler : BazelTaskEventsHandler {
    val testConsole = TestConsoleTree()

    override fun onBuildLogMessage(p0: LogMessageParams) {}
    override fun onBuildTaskStart(p0: TaskStartParams) {}

    override fun onBuildTaskFinish(p0: TaskFinishParams) {}

    override fun onPublishCoverageReport(report: CoverageReport) {}


    override fun onTestConsoleOutput(taskId: TaskId, text: String, isError: Boolean) {
      testConsole.process(text, isError)
    }
  }

  fun newBepServer(taskHandler: BazelTaskEventsHandler): BepServer =
    BepServer(
      project = testBazel.project,
      taskEventsHandler = taskHandler,
      parentId = TaskGroupId("originId").task(""),
      bazelPathsResolver = BazelPathsResolver(testBazel.bazelInfo),
    )

  @Test
  fun `BepEventHandler is called`() {
    val client = MockBuildTaskEventsHandler()

    var handlerCalledTimes = 0
    val bepEventHandler = object : BepEventHandler {
      override fun handleEvent(event: BuildEventStreamProtos.BuildEvent): Boolean {
        handlerCalledTimes++
        return true
      }
    }

    var providerCalledTimes = 0
    val testBepEventHandlerProvider = object : BepEventHandlerProvider {
      override fun create(context: BepEventHandlerContext): BepEventHandler {
        context.taskEventsHandler shouldBe client
        providerCalledTimes++
        return bepEventHandler
      }
    }
    BepEventHandlerProvider.EP_NAME.point.registerExtension(testBepEventHandlerProvider, testBazel.disposable)

    val server = newBepServer(client)

    val buildEventProto = BuildEventStreamProtos.BuildEvent.newBuilder().build()
    val buildEvent = BuildEvent.newBuilder()
      .setBazelEvent(Any.pack(buildEventProto))
      .build()

    server.handleEvent(buildEvent)
    server.handleEvent(buildEvent)

    handlerCalledTimes shouldBe 2
    providerCalledTimes shouldBe 1

    server.handleBuildEventStreamProtosEvent(buildEventProto)
    server.handleBuildEventStreamProtosEvent(buildEventProto)

    handlerCalledTimes shouldBe 4
    providerCalledTimes shouldBe 1
  }

  @ParameterizedTest
  @ValueSource(booleans = [true, false])
  fun `empty test xml reports a target-level node with the target label and status`(passed: Boolean) {
    val client = MockBuildTaskEventsHandler()
    val server = newBepServer(client)
    val label = "//src/go/demo:demo_test"

    val startedEvent =
      BuildEventStreamProtos.BuildEvent
        .newBuilder()
        .apply {
          idBuilder.testResultBuilder.label = label
          started =
            startedBuilder
              .apply {
                uuid = "uuid"
                command = Constants.BAZEL_TEST_COMMAND
              }.build()
        }.build()
    server.handleBuildEventStreamProtosEvent(startedEvent)

    // rules_go without verbose output writes an empty <testsuites> for a passing target.
    val testXml = Files.createTempFile("test", ".xml")
    Files.write(testXml, "<testsuites></testsuites>".toByteArray())

    val testResultEvent =
      BuildEventStreamProtos.BuildEvent
        .newBuilder()
        .apply {
          idBuilder.testResultBuilder.label = label
          testResult =
            testResultBuilder
              .apply {
                status = if (passed) BuildEventStreamProtos.TestStatus.PASSED else BuildEventStreamProtos.TestStatus.FAILED
                addTestActionOutput(
                  BuildEventStreamProtos.File
                    .newBuilder()
                    .apply {
                      name = "test.xml"
                      uri = testXml.toUri().toString()
                    }.build(),
                )
              }.build()
        }.build()
    server.handleBuildEventStreamProtosEvent(testResultEvent)

    val finish =
      client.testConsole.nodes
        .find { it.name == label }
    finish.shouldNotBeNull()
    finish.isDefect shouldBe !passed
  }
}
