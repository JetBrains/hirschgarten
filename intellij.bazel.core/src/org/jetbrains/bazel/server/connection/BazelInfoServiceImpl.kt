package org.jetbrains.bazel.server.connection

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.project.Project
import org.jetbrains.bazel.bazelrunner.BazelInfoResolver
import org.jetbrains.bazel.bazelrunner.BazelInfoService
import org.jetbrains.bazel.bazelrunner.BazelRunner
import org.jetbrains.bazel.commons.BazelInfo
import org.jetbrains.bazel.config.BazelPluginBundle
import org.jetbrains.bazel.config.rootDir
import org.jetbrains.bazel.languages.projectview.projectView
import org.jetbrains.bazel.taskEvents.BazelTaskEventsService
import org.jetbrains.bsp.protocol.TaskId

internal class BazelInfoServiceImpl(private val project: Project) : BazelInfoService {
  override suspend fun resolveBazelInfo(taskId: TaskId?, queryBazelBin: Boolean): BazelInfo {
    if (!TrustedProjects.isProjectTrusted(project))
      error(BazelPluginBundle.message("project.untrusted.bazel.not.run", project.name))

    val workspaceRoot = project.rootDir.toNioPath()
    val projectView = project.projectView()
    val bazelRunner = BazelRunner.create(project, BazelTaskEventsService.getInstance(project), workspaceRoot, projectView)
    return BazelInfoResolver(workspaceRoot).resolveBazelInfo(bazelRunner, projectView, taskId, queryBazelBin)
  }
}
