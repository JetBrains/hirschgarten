package org.jetbrains.bazel.server.model

import com.google.devtools.intellij.aspect.Common.ArtifactLocation
import com.google.devtools.build.lib.query2.proto.proto2api.Build.Target
import com.google.devtools.intellij.ideinfo.IntellijIdeInfo
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.bazelrunner.ShowRepoResult
import org.jetbrains.bazel.commons.BazelRelease
import org.jetbrains.bazel.commons.BazelStatus
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceConfiguration
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceConfigurationId
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import java.nio.file.Path

/**
 * @property bazelStatus the status of the `bazel query` call.
 */
@ApiStatus.Internal
data class PhasedSyncProject(
  val workspaceRoot: Path,
  val bazelRelease: BazelRelease,
  val modules: Map<Label, Target>,
  val bazelStatus: BazelStatus = BazelStatus.SUCCESS,
)

/**
 * Project is the internal model of the project. Bazel/Aspect Model -> Project -> BSP Model
 *
 * @property bazelStatus the status of the aspect build.
 */
@ApiStatus.Internal
data class AspectSyncProject(
  val workspaceRoot: Path,
  val bazelRelease: BazelRelease,
  val bazelStatus: BazelStatus = BazelStatus.SUCCESS,

  // TODO: use abstract BEP artifact access here instead of java.nio.Path
  val targetProtoPaths: Set<Path>,

  val rootTargets: Set<WorkspaceTargetKey>,
  val configurations: Map<WorkspaceConfigurationId, WorkspaceConfiguration>,
  val moduleDefinions: Map<String, ShowRepoResult?>
) {
  operator fun plus(project: AspectSyncProject): AspectSyncProject {
    if (workspaceRoot != project.workspaceRoot) {
      error("Cannot add projects with different workspace roots: $workspaceRoot and ${project.workspaceRoot}")
    }
    if (bazelRelease != project.bazelRelease) {
      error("Cannot add projects with different bazel versions: $bazelRelease and ${project.bazelRelease}")
    }

    val newTargets = targetProtoPaths + project.targetProtoPaths
    return copy(targetProtoPaths = newTargets)
  }
}

@get:ApiStatus.Internal
val IntellijIdeInfo.TargetIdeInfo.sourcesList: Sequence<ArtifactLocation>
  get() = srcsList.asSequence().filter { it.isSource }

@get:ApiStatus.Internal
val IntellijIdeInfo.TargetIdeInfo.generatedSourcesList: Sequence<ArtifactLocation>
  get() = srcsList.asSequence().filter { !it.isSource }
