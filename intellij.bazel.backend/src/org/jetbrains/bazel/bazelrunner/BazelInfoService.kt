package org.jetbrains.bazel.bazelrunner

import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.commons.BazelInfo
import org.jetbrains.bsp.protocol.TaskId

/**
 * Gives the current [BazelInfo] of a project.
 */
@ApiStatus.Internal
interface BazelInfoService {
  /**
   * Calls `bazel info` with the current project view.
   * A sync calls it and passes the result to `BazelServerConnection.runWithServer`.
   * Because of https://youtrack.jetbrains.com/issue/BAZEL-2749, querying bazel-bin destroys server caches
   */
  suspend fun resolveBazelInfo(taskId: TaskId? = null, queryBazelBin: Boolean = true): BazelInfo

  companion object {
    fun getInstance(project: Project): BazelInfoService = project.service()
  }
}
