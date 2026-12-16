package org.jetbrains.bazel.sync

import com.intellij.openapi.extensions.ExtensionPointName
import com.intellij.openapi.project.Project
import com.intellij.platform.util.progress.SequentialProgressReporter
import com.intellij.platform.workspace.storage.MutableEntityStorage
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.progress.syncConsole
import org.jetbrains.bazel.progress.withSubtask
import org.jetbrains.bazel.server.BazelServerFacade
import org.jetbrains.bazel.sync.task.SyncPhase
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceSnapshot
import org.jetbrains.bsp.protocol.TaskId
import org.jetbrains.bsp.protocol.WorkspaceDirectoriesResult

/**
 * Represents a sync hook which will be executed on each sync (if `isEnabled` returns true).
 *
 * It should be used to perform sync actions, e.g., to add a language support.
 */
interface ProjectSyncHook {
  /**
   * Tells the sync mechanism whatever this hook should be executed during sync.
   * It will always be called before each `onSync` call.
   */
  fun isEnabled(project: Project): Boolean = true

  /**
   * Method which will be called during sync. It can perform any type of activity that is part of sync.
   */
  suspend fun onSync(environment: ProjectSyncHookEnvironment)

  companion object {
    @ApiStatus.Internal
    val ep = ExtensionPointName.create<ProjectSyncHook>("org.jetbrains.bazel.projectSyncHook")
  }

  /**
   * @param project project on which sync is executed
   * @param syncScope scope the sync is effectively running with
   * @param server BSP server which is used during sync
   * @param snapshot workspace snapshot published by this sync
   * @param diff diff which was prepared before sync and which should be updated in the hook
   * @param taskId task id which should be used in the sync console as root
   * @param progressReporter should be used to report the progress of the hook
   * @param phase the phase of the sync that runs the hook. A phased sync runs the sync hooks in each phase,
   * and each phase applies a new [diff]. A hook that adds entities to [diff] must run in each phase.
   * @param workspaceDirectories the directories of the workspace, or null when the sync could not compute them.
   * A phased sync computes them one time, and each phase gets the same result.
   */
  @ConsistentCopyVisibility
  data class ProjectSyncHookEnvironment @ApiStatus.Internal constructor(
    val project: Project,
    val syncScope: ProjectSyncScope,
    val server: BazelServerFacade,
    val snapshot: WorkspaceSnapshot,
    val taskId: TaskId,
    val diff: MutableEntityStorage,
    val progressReporter: SequentialProgressReporter,
    val phase: SyncPhase,
    @get:ApiStatus.Internal
    val workspaceDirectories: WorkspaceDirectoriesResult?,
  )
}

val Project.projectSyncHooks: List<ProjectSyncHook>
  @ApiStatus.Internal
  get() =
    ProjectSyncHook.ep
      .extensionList
      .filter { it.isEnabled(this) }

@ApiStatus.Internal
suspend fun <T> ProjectSyncHook.ProjectSyncHookEnvironment.withSubtask(text: String, block: suspend (subtaskId: TaskId) -> T) =
  project.syncConsole.withSubtask(progressReporter, taskId.subTask(text), text, block)
