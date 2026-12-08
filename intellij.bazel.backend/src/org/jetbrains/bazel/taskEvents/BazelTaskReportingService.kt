package org.jetbrains.bazel.taskEvents

import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.server.sync.RawProgressReporterProvider
import org.jetbrains.bsp.protocol.BazelTaskEventsHandler

/**
 * Gives the receivers of the events and the progress of a Bazel command.
 * The Bazel plugin gives [BazelTaskEventsService] and the progress of the coroutine.
 * The language server gives its own handler and progress reporter.
 */
@ApiStatus.Internal
interface BazelTaskReportingService {
  val taskEventsHandler: BazelTaskEventsHandler

  /** Gives the progress reporter of a Bazel build. */
  val rawProgressReporterProvider: RawProgressReporterProvider
    get() = RawProgressReporterProvider.current()

  companion object {
    fun getInstance(project: Project): BazelTaskReportingService = project.service()
  }
}
