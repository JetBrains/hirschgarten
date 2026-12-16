package org.jetbrains.bazel.sync.workspace

import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.commons.BazelStatus
import org.jetbrains.bazel.commons.RepoMapping
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceConfiguration
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceConfigurationId
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import org.jetbrains.bsp.protocol.BuildTarget

/**
 * @property bazelStatus the status of the Bazel call that resolved the workspace.
 */
@ApiStatus.Internal
data class BazelResolvedWorkspace(
  val workspaceName: String?,
  val repoMapping: RepoMapping,
  val rootTargets: Set<WorkspaceTargetKey>,
  val targets: List<BuildTarget>,
  val bazelStatus: BazelStatus = BazelStatus.SUCCESS,
  val configurations: Map<WorkspaceConfigurationId, WorkspaceConfiguration>,
  /**
   * The labels of all targets that the query of the first phase found and the sync covers.
   * These include the targets that [targets] leaves out because their kind is not supported.
   * `null` when no query ran, or when the query result can be partial.
   */
  val queriedTargetLabels: List<Label>? = null,
)
