package org.jetbrains.bazel.run

import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.ide.soundSignals.IdeSoundSignals
import com.intellij.ide.soundSignals.SoundSignalPlayer
import com.intellij.ide.soundSignals.notificationSound
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.common.timeoutRunBlocking
import com.intellij.testFramework.replaceService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.jetbrains.bazel.commons.BazelStatus
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.run.config.BazelRunConfiguration
import org.jetbrains.bazel.run.config.bazelRunConfigurationFactory
import org.jetbrains.bazel.run.debugInfo.DebugBuildFailedException
import org.jetbrains.bazel.run.debugInfo.buildExecutable
import org.jetbrains.bazel.run.debugInfo.withDebugPreparation
import org.jetbrains.bazel.server.tasks.runBuildTargetTask
import org.jetbrains.bazel.taskEvents.BazelTaskEventsService
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.testproject.buildServer
import org.jetbrains.bazel.test.framework.testproject.testBazelProjectFixture
import org.jetbrains.bazel.workspace.model.test.framework.BuildServerMock
import org.jetbrains.bsp.protocol.BuildFinished
import org.jetbrains.bsp.protocol.CompileParams
import org.jetbrains.bsp.protocol.CompileResult
import org.jetbrains.bsp.protocol.RunParams
import org.jetbrains.bsp.protocol.RunResult
import org.jetbrains.bsp.protocol.TaskFinishParams
import org.jetbrains.bsp.protocol.TaskGroupId
import org.jetbrains.bsp.protocol.TestParams
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockingDetails
import org.mockito.Mockito.verify
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@BazelTestApplication
class BazelBuildSoundTest {
  private val testBazel by testBazelProjectFixture()
  private val target = Label.parse("//app:bin")
  private val player = mock(SoundSignalPlayer::class.java)

  @BeforeEach
  fun setUp() {
    ApplicationManager.getApplication().replaceService(SoundSignalPlayer::class.java, player, testBazel.disposable)
  }

  @Test
  fun `a canceled build and the next successful build each play one info sound`(): Unit = timeoutRunBlocking {
    assertFailsWith<CancellationException> { build { throw CancellationException() } }
    verifyBuildSound(NotificationType.INFORMATION)

    clearInvocations(player)
    build { BazelStatus.SUCCESS }
    verifyBuildSound(NotificationType.INFORMATION)
  }

  @Test
  fun `a failed build plays one error sound`(): Unit = timeoutRunBlocking {
    build { BazelStatus.BUILD_ERROR }
    verifyBuildSound(NotificationType.ERROR)
  }

  @Test
  fun `a failure to start Bazel plays an error and propagates the exception`(): Unit = timeoutRunBlocking {
    assertFailsWith<IOException> { build { throw IOException("Cannot start Bazel") } }
    verifyBuildSound(NotificationType.ERROR)
  }

  @Test
  fun `a failed debug build plays one error`(): Unit = timeoutRunBlocking {
    testBazel.buildServer(BuildServerMock(runResult = RunResult(TaskGroupId.EMPTY.task("debug"), 1, buildStatus = BazelStatus.BUILD_ERROR)))
    assertFailsWith<DebugBuildFailedException> {
      withDebugPreparation(testBazel.project, target, "app") { buildExecutable(rebuild = false, additionalBazelParams = emptyList()) }
    }
    verifyBuildSound(NotificationType.ERROR)
  }

  @ParameterizedTest
  @CsvSource("SUCCESS, 1, INFORMATION", "CANCEL, 8, INFORMATION", "BAD_COMMAND_LINE_ARGUMENTS, 2, ERROR")
  fun `Run uses the build status for the sound`(status: BazelStatus, code: Int, sound: NotificationType): Unit = timeoutRunBlocking {
    testBazel.buildServer(BuildServerMock(runResult = RunResult(TaskGroupId.EMPTY.task("run"), code, buildStatus = status)))
    execute("GenericRunHandlerProvider", target)
    verifyBuildSound(sound)
  }

  @ParameterizedTest
  @CsvSource(
    "SUCCESS,     0, false, INFORMATION",
    "SUCCESS,     0, true,  INFORMATION",
    "BUILD_ERROR, 1, false, ERROR",
  )
  fun `Run plays one sound at build finish`(
    status: BazelStatus,
    exitCode: Int,
    failAfterBuild: Boolean,
    sound: NotificationType,
  ): Unit = timeoutRunBlocking {
    var soundCountAtBuildFinish = 0
    testBazel.buildServer(object : BuildServerMock() {
      override suspend fun buildTargetRun(runParams: RunParams): RunResult {
        BazelTaskEventsService.getInstance(testBazel.project).onBuildTaskFinish(
          TaskFinishParams(runParams.taskId, message = "Finished", status = status, data = BuildFinished),
        )
        soundCountAtBuildFinish = buildSoundCount()
        if (failAfterBuild) throw IOException("Lost the event stream")
        return RunResult(runParams.taskId, exitCode, buildStatus = status)
      }
    })
    execute("GenericRunHandlerProvider", target)
    assertEquals(1, soundCountAtBuildFinish)
    verifyBuildSound(sound)
  }

  @Test
  fun `failed tests do not trigger a build sound`(): Unit = timeoutRunBlocking {
    var testsRan = false
    testBazel.buildServer(object : BuildServerMock() {
      override suspend fun buildTargetTest(testParams: TestParams): RunResult {
        testsRan = true
        return RunResult(testParams.taskId, exitCode = 3, buildStatus = BazelStatus.SUCCESS)
      }
    })
    execute("GenericTestHandlerProvider", Label.parse("//app:test"))
    assertTrue(testsRan)
    assertEquals(0, buildSoundCount())
  }

  private suspend fun build(status: () -> BazelStatus) {
    testBazel.buildServer(object : BuildServerMock() {
      override suspend fun buildTargetCompile(compileParams: CompileParams) = CompileResult(status())
    })
    runBuildTargetTask(listOf(target), testBazel.project)
  }

  private suspend fun execute(providerId: String, label: Label) {
    val configuration = bazelRunConfigurationFactory.createTemplateConfiguration(testBazel.project) as BazelRunConfiguration
    configuration.updateRunProvider(listOf(label), requireNotNull(RunHandlerProvider.findRunHandlerProvider(providerId)))
    val executor = DefaultRunExecutor.getRunExecutorInstance()
    val environment = ExecutionEnvironmentBuilder.create(executor, configuration).build()
    val result = withContext(Dispatchers.EDT) {
      environment.state!!.execute(executor, environment.runner)!!.also { it.processHandler.startNotify() }
    }
    try {
      assertTrue(runInterruptible(Dispatchers.IO) { result.processHandler.waitFor() }, "$label did not terminate")
    }
    finally {
      withContext(NonCancellable + Dispatchers.EDT) {
        result.executionConsole?.let(Disposer::dispose)
      }
    }
  }

  private fun buildSoundCount(): Int =
    mockingDetails(player).invocations.count {
      it.method.name == "play" && it.arguments.firstOrNull() == IdeSoundSignals.BUILD_FINISHED
    }

  private fun verifyBuildSound(type: NotificationType) {
    assertEquals(1, buildSoundCount())
    verify(player).play(IdeSoundSignals.BUILD_FINISHED, notificationSound(type))
  }
}
