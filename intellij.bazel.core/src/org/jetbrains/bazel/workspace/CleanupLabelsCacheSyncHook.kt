package org.jetbrains.bazel.workspace

import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.sync.ProjectPostSyncHook
import org.jetbrains.bazel.sync.SyncCache
import org.jetbrains.bazel.sync.task.SyncPhase

internal class CleanupLabelsCacheSyncHook : ProjectPostSyncHook {
  override suspend fun onPostSync(environment: ProjectPostSyncHook.ProjectPostSyncHookEnvironment) {
    // The second phase of a phased sync uses the labels of the first phase again.
    if (environment.phase != SyncPhase.SECOND)
      return
    Label.cleanInternCache()
  }
}
