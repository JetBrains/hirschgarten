package org.jetbrains.bazel.taskEvents

import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.commons.BazelStatus
import org.jetbrains.bsp.protocol.TaskId
import java.nio.file.Path

@ApiStatus.Internal
interface BazelTaskListener {
  fun onOutputStream(taskId: TaskId?, text: String) {}

  fun onErrorStream(taskId: TaskId?, text: String) {}

  fun onTaskStart(
    taskId: TaskId,
    message: String,
    data: Any?,
  ) {
  }

  fun onTaskFinish(
    taskId: TaskId,
    message: String,
    status: BazelStatus,
    data: Any?,
  ) {
  }

  fun onLogMessage(taskId: TaskId, message: String) {}
  fun onPublishCoverageReport(coverageReport: Path) {}
  fun onTestConsoleOutput(text: String, isError: Boolean) {}
  fun onCachedTestLog(testLog: Path) {}
}
