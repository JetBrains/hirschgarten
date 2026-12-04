package org.jetbrains.bazel.sync.workspace.importer

import com.intellij.openapi.extensions.ExtensionPointName
import com.intellij.openapi.project.Project
import com.intellij.platform.backend.workspace.WorkspaceModel
import com.intellij.platform.workspace.storage.ImmutableEntityStorage
import com.intellij.platform.workspace.storage.MutableEntityStorage
import com.intellij.platform.workspace.storage.url.VirtualFileUrlManager
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.label.Label
import java.nio.file.Path


@ApiStatus.Internal
data class WorkspaceUpdaterContext(
  val project: Project,
  val vfuManager: VirtualFileUrlManager,
  val workspaceModel: WorkspaceModel,
  val currentSnapshot: ImmutableEntityStorage,
  val entityStorageDiff: MutableEntityStorage,
)


/**
 * Adds and removes single source files of a language between two syncs.
 *
 * The file event processing makes one updater for each batch of file events.
 * It calls [addFileToTarget] and [removeFileFromTarget] for each pair of a file and a target, then [commit] once.
 */
@ApiStatus.Internal
interface BazelWorkspaceUpdater {
  /**
   * Returns `true` when this updater handles the file. Then the default processing does not change the module entities of [label].
   *
   * [newPath] is not `null` when a move or a rename takes the file out of [label].
   * Then the file is at [newPath], and a model that follows a moved file can have it there.
   */
  suspend fun removeFileFromTarget(label: Label, path: Path, newPath: Path?): Boolean

  /**
   * Returns `true` when this updater handles the file. Then the default processing does not change the module entities of [label].
   */
  suspend fun addFileToTarget(label: Label, path: Path): Boolean

  /**
   * Applies the changes of the batch to a model of this updater.
   * The file event processing calls it after it applies [WorkspaceUpdaterContext.entityStorageDiff].
   */
  suspend fun commit() {}

  companion object {
    val EMPTY: BazelWorkspaceUpdater = object : BazelWorkspaceUpdater {
      override suspend fun removeFileFromTarget(label: Label, path: Path, newPath: Path?): Boolean = false
      override suspend fun addFileToTarget(label: Label, path: Path): Boolean = false
    }
  }
}

/**
 * Makes a [BazelWorkspaceUpdater] for each batch of file events.
 */
@ApiStatus.Internal
interface BazelWorkspaceUpdaterFactory {
  fun createWorkspaceUpdater(context: WorkspaceUpdaterContext): BazelWorkspaceUpdater

  companion object {
    val EP_NAME: ExtensionPointName<BazelWorkspaceUpdaterFactory> = ExtensionPointName("org.jetbrains.bazel.workspaceUpdaterFactory")
  }
}
