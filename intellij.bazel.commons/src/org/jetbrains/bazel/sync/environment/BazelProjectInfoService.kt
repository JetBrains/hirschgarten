package org.jetbrains.bazel.sync.environment

import com.intellij.openapi.components.serviceOrNull
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import org.jetbrains.annotations.ApiStatus

@ApiStatus.Internal
interface BazelProjectInfoService {
  val isBazelProject: Boolean
  val projectRootDir: VirtualFile?
}

/** Without `intellij.bazel.core` (JetBrains Light, frontend) no project is a Bazel project. */
val Project.bazelProjectInfo: BazelProjectInfoService
  @ApiStatus.Internal
  get() = this.serviceOrNull<BazelProjectInfoService>() ?: NoBazelProjectInfo

private object NoBazelProjectInfo : BazelProjectInfoService {
  override val isBazelProject: Boolean get() = false
  override val projectRootDir: VirtualFile? get() = null
}

@ApiStatus.Internal
fun BazelProjectInfoService.getProjectRootDirOrThrow(): VirtualFile {
  return projectRootDir ?: error("Project root directory is not initialized")
}
