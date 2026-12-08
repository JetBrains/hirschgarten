package org.jetbrains.bazel.server.connection

import com.intellij.openapi.project.Project
import org.jetbrains.bazel.taskEvents.BazelTaskReportingService
import org.jetbrains.bazel.taskEvents.BazelTaskEventsService
import org.jetbrains.bsp.protocol.BazelTaskEventsHandler

internal class BazelTaskReportingServiceImpl(private val project: Project) : BazelTaskReportingService {
  override val taskEventsHandler: BazelTaskEventsHandler
    get() = BazelTaskEventsService.getInstance(project)
}
