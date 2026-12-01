package org.jetbrains.bazel.server.tasks

import com.intellij.diagnostic.rethrowControlFlowException
import com.intellij.ide.soundSignals.IdeSoundSignals
import com.intellij.ide.soundSignals.SoundSignalPlayer
import com.intellij.ide.soundSignals.notificationSound
import com.intellij.notification.NotificationType
import org.jetbrains.bazel.commons.BazelStatus
import org.jetbrains.bsp.protocol.RunResult
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException

internal class BazelBuildSound {
  private val finished = AtomicBoolean()

  inline fun playForBuild(build: () -> BazelStatus): BazelStatus =
    withFailureSound(build).also(::play)

  inline fun playForRun(run: () -> RunResult): RunResult =
    withFailureSound(run).also { play(it.buildStatus) }

  fun play(status: BazelStatus) {
    if (!finished.compareAndSet(false, true)) return
    val type = when (status) {
      BazelStatus.SUCCESS, BazelStatus.CANCEL -> NotificationType.INFORMATION
      BazelStatus.BAD_COMMAND_LINE_ARGUMENTS, BazelStatus.BUILD_ERROR,
      BazelStatus.OOM_ERROR, BazelStatus.FATAL_ERROR -> NotificationType.ERROR
    }
    SoundSignalPlayer.getInstance().play(IdeSoundSignals.BUILD_FINISHED, notificationSound(type))
  }

  private inline fun <T> withFailureSound(command: () -> T): T = try {
    command()
  }
  catch (e: CancellationException) {
    play(BazelStatus.CANCEL)
    throw e
  }
  catch (e: Exception) {
    rethrowControlFlowException(e)
    play(BazelStatus.FATAL_ERROR)
    throw e
  }
}
