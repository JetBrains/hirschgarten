package org.jetbrains.bazel.run.task

import com.intellij.build.events.impl.FailureResultImpl
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.commons.BazelStatus
import org.jetbrains.bazel.config.BazelBackendBundle
import org.jetbrains.bazel.progress.TaskConsole
import org.jetbrains.bazel.taskEvents.BazelTaskListener
import org.jetbrains.bsp.protocol.TaskId

@ApiStatus.Internal
class BazelBuildTaskListener(val taskConsole: TaskConsole) : BazelTaskListener {
  override fun onLogMessage(taskId: TaskId, message: String) {
    taskConsole.addMessage(taskId, message)
  }
}

@ApiStatus.Internal
fun finishBuildConsoleTaskWithProperResult(
  taskId: TaskId,
  status: BazelStatus,
  bspBuildConsole: TaskConsole,
): Unit = when (status) {
  BazelStatus.SUCCESS -> bspBuildConsole.finishTask(taskId, BazelBackendBundle.message("console.task.status.ok"))
  BazelStatus.CANCEL -> bspBuildConsole.finishTask(taskId, BazelBackendBundle.message("console.task.status.cancelled"))
  else ->
    bspBuildConsole.finishTask(
      taskId,
      BazelBackendBundle.message("console.task.status.error"),
      FailureResultImpl(),
    )
}
