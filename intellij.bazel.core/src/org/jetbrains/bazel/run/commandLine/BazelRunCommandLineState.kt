package org.jetbrains.bazel.run.commandLine

import com.intellij.execution.ExecutionException
import com.intellij.execution.runners.ExecutionEnvironment
import kotlinx.coroutines.CompletableDeferred
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.commons.BazelStatus
import org.jetbrains.bazel.config.BazelPluginBundle
import org.jetbrains.bazel.run.BazelCommandLineStateBase
import org.jetbrains.bazel.run.BazelProcessHandler
import org.jetbrains.bazel.run.config.BazelRunConfiguration
import org.jetbrains.bazel.run.state.AbstractGenericRunState
import org.jetbrains.bazel.run.task.BazelRunTaskListener
import org.jetbrains.bazel.server.BazelServerFacade
import org.jetbrains.bazel.server.tasks.BazelBuildSound
import org.jetbrains.bazel.taskEvents.BazelTaskListener
import org.jetbrains.bsp.protocol.BuildFinished
import org.jetbrains.bsp.protocol.RunParams
import org.jetbrains.bsp.protocol.TaskId

@ApiStatus.Internal
class BazelRunCommandLineState(environment: ExecutionEnvironment, private val runState: AbstractGenericRunState<*>) :
  BazelCommandLineStateBase(environment) {
  private val configuration = BazelRunConfiguration.get(environment)
  private val buildSound = BazelBuildSound()

  override fun createAndAddTaskListener(handler: BazelProcessHandler): BazelTaskListener = object : BazelRunTaskListener(handler) {
    override fun onTaskFinish(taskId: TaskId, message: String, status: BazelStatus, data: Any?) {
      super.onTaskFinish(taskId, message, status, data)
      if (data is BuildFinished) buildSound.play(status)
    }
  }

  override suspend fun runCommand(
    server: BazelServerFacade,
    pidDeferred: CompletableDeferred<Long?>,
    handler: BazelProcessHandler,
  ): Int {
    if (configuration.targets.singleOrNull() == null) {
      throw ExecutionException(BazelPluginBundle.message("bsp.run.error.cannotRun"))
    }

    val runParams =
      RunParams(
        target = configuration.targets.single(),
        taskId = taskGroupId.task("run"),
        checkVisibility = configuration.doVisibilityCheck,
        arguments = parseAsProgramArguments(runState.programArguments),
        environmentVariables = runState.env.envs,
        additionalBazelParams = parseAsProgramArguments(runState.additionalBazelParams),
        pidDeferred = pidDeferred,
      )
    return withBuildConsoleTask(runParams.taskId) {
      buildSound.playForRun { server.buildTargetRun(runParams) }
    }
  }
}
