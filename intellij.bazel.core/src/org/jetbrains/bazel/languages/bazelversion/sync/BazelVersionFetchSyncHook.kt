package org.jetbrains.bazel.languages.bazelversion.sync

import com.intellij.openapi.components.service
import org.jetbrains.bazel.config.rootDir
import org.jetbrains.bazel.languages.bazelversion.service.BazelVersionCheckerService
import org.jetbrains.bazel.languages.bazelversion.service.BazelVersionWorkspaceResolver
import org.jetbrains.bazel.sync.ProjectPostSyncHook
import org.jetbrains.bazel.sync.task.SyncPhase

internal class BazelVersionFetchSyncHook : ProjectPostSyncHook {
  override suspend fun onPostSync(environment: ProjectPostSyncHook.ProjectPostSyncHookEnvironment) {
    // The version does not depend on the project model, so one request for each sync is enough.
    if (environment.phase != SyncPhase.SECOND)
      return
    val workspaceDir = environment.project.rootDir.toNioPath()
    val currentVersion = BazelVersionWorkspaceResolver.resolveBazelVersionFromWorkspace(workspaceDir)
    environment.project
      .service<BazelVersionCheckerService>()
      .refreshLatestBazelVersion(environment.project, currentVersion)
  }
}
