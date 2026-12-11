package org.jetbrains.bazel.run.task

import com.intellij.execution.process.AnsiEscapeDecoder
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessOutputType
import com.intellij.execution.ui.RunContentManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.util.Key
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.commons.BazelStatus
import org.jetbrains.bazel.coroutines.BazelCoroutineService
import org.jetbrains.bazel.progress.ConsoleService
import org.jetbrains.bazel.run.BazelProcessHandler
import org.jetbrains.bazel.server.bep.AnsiEscapeCodes
import org.jetbrains.bazel.taskEvents.BazelTaskListener
import org.jetbrains.bsp.protocol.TaskId

/**
 * Shows the output of the target in the console of the [handler].
 * Sends the build output of a `bazel run/test` to the build console, as `bazel build` does.
 */
@ApiStatus.Internal
open class BazelRunTaskListener(protected val handler: ProcessHandler) : BazelTaskListener {
  private val ansiEscapeDecoder = AnsiEscapeDecoder()
  private val buildListener: BazelBuildTaskListener? =
    (handler as? BazelProcessHandler)?.let { BazelBuildTaskListener(ConsoleService.getInstance(it.project).buildConsole) }
  private var bazelOutputPhase = BazelOutputPhase.BUILD
  private var runContentShown = false

  override fun onOutputStream(taskId: TaskId?, text: String) {
    notifyBazelOutput(text, ProcessOutputType.STDOUT)
  }

  override fun onErrorStream(taskId: TaskId?, text: String) {
    notifyBazelOutput(text, ProcessOutputType.STDERR)
  }

  override fun onLogMessage(taskId: TaskId, message: String) {
    val buildListener = buildListener ?: return notifyBazelOutput(message, ProcessOutputType.STDOUT)
    val text = AnsiEscapeCodes.strip(message)
    when (bazelOutputPhase) {
      BazelOutputPhase.BUILD -> {
        buildListener.onLogMessage(taskId, message)
        if ("INFO" in text && "Running command line:" in text) {
          bazelOutputPhase = BazelOutputPhase.AFTER_BUILD
          finishBuildConsoleTaskWithProperResult(taskId, BazelStatus.SUCCESS, buildListener.taskConsole)
          showRunContent()
        }
      }
      BazelOutputPhase.AFTER_BUILD -> {
        if (!isBareInfoOrAfterBuildMessage(text)) {
          bazelOutputPhase = BazelOutputPhase.RUN
          notifyBazelOutput(message, ProcessOutputType.STDOUT)
        }
      }
      BazelOutputPhase.RUN -> {
        notifyBazelOutput(message, ProcessOutputType.STDOUT)
      }
    }
  }

  protected fun showRunContent() {
    if (handler !is BazelProcessHandler || runContentShown) return
    runContentShown = true
    BazelCoroutineService.getInstance(handler.project).start {
      withContext(Dispatchers.EDT) {
        RunContentManager.getInstance(handler.project).toFrontRunContent(handler.executor, handler)
      }
    }
  }

  private fun isBareInfoOrAfterBuildMessage(text: String): Boolean =
    text.isBlank() || text.trim().endsWith("INFO:") || "INFO" in text && AFTER_BUILD_MESSAGES.any { it in text }

  private fun notifyBazelOutput(text: String, outputType: ProcessOutputType) {
    ansiEscapeDecoder.escapeText(text, outputType) { s: String, key: Key<Any> -> handler.notifyTextAvailable(s, key) }
  }

  private enum class BazelOutputPhase { BUILD, AFTER_BUILD, RUN }

  /**
   * Bazel prints these messages (depending on the flags) *after* "Running command line:". We drop them, so that they don't go to the run console.
   */
  private val AFTER_BUILD_MESSAGES = listOf("Build Event Protocol files produced successfully", "Streaming build results to:", "FileTransport closed")
}
