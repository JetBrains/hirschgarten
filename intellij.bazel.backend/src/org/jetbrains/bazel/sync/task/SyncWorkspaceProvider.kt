package org.jetbrains.bazel.sync.task

import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.commons.RepoMapping
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.server.BazelServerFacade
import org.jetbrains.bsp.protocol.TaskId

/**
 * The phase of a sync.
 *
 * A phased sync runs [FIRST] and then [SECOND]. Each other sync runs [SECOND] only.
 * Each phase applies a project model and runs the sync hooks and the post-sync hooks.
 * A hook that must run one time for each sync runs in [SECOND].
 * Each sync ends with the post-sync hooks of [SECOND], also when it stops before the second phase.
 * Then the hooks get no project model update.
 */
@ApiStatus.Internal
enum class SyncPhase {
  /** Loads the target structure with `bazel query`. The project model has no dependencies and no generated sources. */
  FIRST,

  /** Runs the aspect sync. Its project model is the final model of the sync. */
  SECOND,
}

@ApiStatus.Internal
data class SyncWorkspaceContext(
  val phase: SyncPhase,
  val buildProject: Boolean,
  val allKnownTargets: List<Label>?,
  val knownRepoMapping: RepoMapping?,
  val server: BazelServerFacade,
  val taskId: TaskId,
)

@ApiStatus.Internal
enum class SyncWorkspaceStatus {
  SUCCESS,

  // partial error
  PARTIAL,

  // error and no targets
  FATAL,
}
