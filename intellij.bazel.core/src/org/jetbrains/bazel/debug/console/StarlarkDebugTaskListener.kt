package org.jetbrains.bazel.debug.console

import com.intellij.build.BuildTextConsoleView
import com.intellij.execution.process.ProcessOutputType
import org.jetbrains.bazel.taskEvents.BazelTaskListener
import org.jetbrains.bsp.protocol.TaskId

internal class StarlarkDebugTaskListener(private val console: BuildTextConsoleView) : BazelTaskListener {
  /** Function for checking if debug execution is currently suspended */
  private var debugPausedChecker: (() -> Boolean)? = null

  fun setDebugPausedChecker(newDebugPausedChecker: () -> Boolean) {
    debugPausedChecker = newDebugPausedChecker
  }

  override fun onLogMessage(taskId: TaskId, message: String) {
    // bazelbsp server erroneously sends a redundant log message in a loop when the debugging session is suspended
    if (debugPausedChecker?.invoke() != true) console.print(message, ProcessOutputType.STDOUT)
  }
}
