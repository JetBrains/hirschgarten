package org.jetbrains.bazel.sync.workspace.snapshot

import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.config.isBazelProject
import org.jetbrains.bazel.sync.workspace.persistence.WorkspaceSnapshotService
import org.jetbrains.bsp.protocol.BuildTarget
import org.jetbrains.bsp.protocol.BuildTargetData

@ApiStatus.Internal
inline fun <reified T : BuildTargetData> BuildTarget.findBuildData(): T? = data.filterIsInstance<T>().firstOrNull()

@ApiStatus.Internal
inline fun <reified T : BuildTargetData> BuildTarget.hasBuildData(): Boolean = findBuildData<T>() != null

@ApiStatus.Internal
inline fun <reified T : BuildTargetData> Sequence<BuildTarget>.filterBuildTarget(): Sequence<Pair<BuildTarget, T>> =
  mapNotNull { target -> target.findBuildData<T>()?.let { data -> target to data } }

@get:ApiStatus.Internal
val WorkspaceSnapshot.allTargets: Sequence<BuildTarget>
  get(): Sequence<BuildTarget> = targetGraph.allTargets.mapNotNull { targets.findTargetByKey(it) }

@get:ApiStatus.Internal
val WorkspaceSnapshot.commonSyncConfig: CommonWorkspaceSyncConfig
  get() = syncConfigs.filterIsInstance<CommonWorkspaceSyncConfig>().first()

@get:ApiStatus.Internal
val WorkspaceSnapshot.hasCommonSyncConfig: Boolean
  get() = syncConfigs.any { it is CommonWorkspaceSyncConfig }

@get:ApiStatus.Internal
val Project.workspaceSnapshotOrNull: WorkspaceSnapshot?
  get() = service<WorkspaceSnapshotService>().snapshot.value.takeIf { it !== WorkspaceSnapshot.EMPTY }


/**
 * Same as [workspaceSnapshotOrNull] but does not assume this is a Bazel project.
 */
@get:ApiStatus.Internal
val Project.safeWorkspaceSnapshotOrNull: WorkspaceSnapshot?
  get() {
    if (!isBazelProject) return null
    return service<WorkspaceSnapshotService>().snapshot.value.takeIf { it !== WorkspaceSnapshot.EMPTY }
  }

/**
 * Await initial workspace snapshot load, return `null` when snapshot is [WorkspaceSnapshot.EMPTY]`
 */
@ApiStatus.Internal
suspend fun Project.currentWorkspaceSnapshotOrNull(): WorkspaceSnapshot? =
  service<WorkspaceSnapshotService>().currentSnapshot().takeIf { it !== WorkspaceSnapshot.EMPTY }
