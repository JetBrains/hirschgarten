package org.jetbrains.bazel.clion.workspace.entities

import com.intellij.platform.workspace.storage.EntitySource
import com.intellij.platform.workspace.storage.WorkspaceEntity
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import org.jetbrains.bazel.workspacemodel.entities.WorkspaceModelTargetKey

/** The Bazel targets that share one C/C++ resolve configuration. */
@ApiStatus.Internal
interface CcResolveConfigurationTargetsEntity : WorkspaceEntity {
  /** The unique ID of the resolve configuration in the OC workspace. */
  val resolveConfigurationId: String
  val targetKeys: List<WorkspaceModelTargetKey>

  companion object {
    fun create(id: String, targets: List<WorkspaceTargetKey>, source: EntitySource): CcResolveConfigurationTargetsEntityBuilder =
      CcResolveConfigurationTargetsEntity(id, targets.map { WorkspaceModelTargetKey.of(it) }, source)
  }
}
