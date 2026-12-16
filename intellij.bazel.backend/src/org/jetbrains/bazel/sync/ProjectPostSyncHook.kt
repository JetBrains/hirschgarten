package org.jetbrains.bazel.sync

import com.intellij.openapi.extensions.ExtensionPointName
import com.intellij.openapi.project.Project
import com.intellij.platform.util.progress.SequentialProgressReporter
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.progress.syncConsole
import org.jetbrains.bazel.progress.withSubtask
import org.jetbrains.bazel.sync.task.SyncPhase
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceSnapshot
import org.jetbrains.bsp.protocol.TaskId

/**
 * Represents a post-sync hook which will be executed after each sync (if `isEnabled` returns true).
 *
 * It should be used to perform post-sync actions, e.g., code cleanup after sync.
 * It's guaranteed that hook will be called *after* all [ProjectSyncHook] calls.
 */
interface ProjectPostSyncHook {
  /**
   * Tells the sync mechanism whatever this hook should be executed after a sync.
   * It will always be called before each `onPostSync` call.
   */
  fun isEnabled(project: Project): Boolean = true

  /**
   * Method which will be called after a sync.
   */
  suspend fun onPostSync(environment: ProjectPostSyncHookEnvironment)

  companion object {
    @JvmField
    @ApiStatus.Internal
    val ep = ExtensionPointName.create<ProjectPostSyncHook>("org.jetbrains.bazel.projectPostSyncHook")
  }

  /**
   * @param project project on which sync is executed
   * @param taskId task id which should be used in the sync console as root
   * @param progressReporter should be used to report the progress of the hook
   * @param projectModelUpdated whether the workspace model, TargetUtils, etc., were updated during sync or not (because of a sync failure)
   * @param phase the phase of the sync that runs the hook. A phased sync runs the post-sync hooks after each phase.
   * A hook that must run one time for each sync runs in [SyncPhase.SECOND].
   */
  data class ProjectPostSyncHookEnvironment(
    val project: Project,
    val taskId: TaskId,
    val progressReporter: SequentialProgressReporter,
    val projectModelUpdated: Boolean,
    @get:ApiStatus.Internal
    val phase: SyncPhase,
  )
}

val Project.projectPostSyncHooks: List<ProjectPostSyncHook>
  @ApiStatus.Internal
  get() = ProjectPostSyncHook.ep.extensionList.filter { it.isEnabled(this) }

@ApiStatus.Internal
suspend fun <T> ProjectPostSyncHook.ProjectPostSyncHookEnvironment.withSubtask(text: String, block: suspend (subtaskId: TaskId) -> T): T =
  project.syncConsole.withSubtask(progressReporter, taskId.subTask(text), text, block)
