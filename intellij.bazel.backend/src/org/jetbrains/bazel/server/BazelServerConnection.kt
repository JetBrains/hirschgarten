package org.jetbrains.bazel.server

import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.bazelrunner.BazelInfoService
import org.jetbrains.bazel.commons.BazelInfo
import org.jetbrains.bazel.sync.workspace.persistence.WorkspaceSnapshotService
import org.jetbrains.bsp.protocol.TaskId
import java.nio.file.Path

/**
 * Gives access to the [BazelServerFacade] of a project.
 */
@ApiStatus.Internal
interface BazelServerConnection {
  /**
   * Creates a server from the current project view and [bazelInfo], and runs [task] with it.
   * Without [bazelInfo], the server takes the [BazelInfo] of the workspace snapshot.
   * Without a workspace snapshot, server takes the [BazelInfo] of the last server.
   * Connection calls `bazel info` only when there is neither.
   *
   * Each call creates its own server. Pass the server to the code that needs it. Do not nest calls.
   */
  suspend fun <T> runWithServer(
    taskId: TaskId? = null,
    bazelInfo: BazelInfo? = null,
    task: suspend (server: BazelServerFacade) -> T,
  ): T
}

/**
 * Returns the [BazelInfo] of the workspace snapshot, or `null` when no sync of [workspaceRoot] wrote one.
 */
@ApiStatus.Internal
suspend fun Project.snapshotBazelInfo(workspaceRoot: Path): BazelInfo? =
  service<WorkspaceSnapshotService>().currentSnapshot().bazelInfo
    .takeIf { it.workspaceRoot == workspaceRoot && it != BazelInfo.DEFAULT }

val Project.connection: BazelServerConnection
  @ApiStatus.Internal
  get() = BazelServerService.getInstance(this).connection

@ApiStatus.Internal
interface BazelServerService {
  val connection: BazelServerConnection

  companion object {
    fun getInstance(project: Project): BazelServerService = project.getService(BazelServerService::class.java)
  }
}
