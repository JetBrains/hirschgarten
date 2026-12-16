package org.jetbrains.bazel.sync.workspace.mapper

import com.intellij.build.events.MessageEvent
import com.intellij.openapi.project.Project
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.commons.BazelStatus
import org.jetbrains.bazel.commons.RepoMapping
import org.jetbrains.bazel.commons.constants.Constants
import org.jetbrains.bazel.config.BazelBackendBundle
import org.jetbrains.bazel.ignore.BazelIgnoreService
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.languages.projectview.dropNoIde
import org.jetbrains.bazel.progress.syncConsole
import org.jetbrains.bazel.progress.withSubtask
import org.jetbrains.bazel.server.BazelServerFacade
import org.jetbrains.bazel.server.bzlmod.extendRepoMapping
import org.jetbrains.bazel.sync.ProjectSyncAbortException
import org.jetbrains.bazel.sync.workspace.BazelResolvedWorkspace
import org.jetbrains.bsp.protocol.BuildTarget
import org.jetbrains.bsp.protocol.TaskId
import org.jetbrains.bsp.protocol.WorkspaceBuildTargetParams
import org.jetbrains.bsp.protocol.WorkspaceBuildTargetPhasedParams
import org.jetbrains.bsp.protocol.WorkspaceBuildTargetSelector
import org.jetbrains.bsp.protocol.id
import java.nio.file.Path

@ApiStatus.Internal
object BazelWorkspaceResolver {
  /**
   * Resolves the target structure with `bazel query`.
   *
   * A query with errors in some packages gives a partial result, and the aspect sync can still give a correct project model.
   * A fatal Bazel failure, such as an out-of-memory error, a crash or an interrupt, makes the aspect sync fail in the same way.
   * Then this function reports the failure and throws [ProjectSyncAbortException], which stops the sync.
   */
  suspend fun fetchPhasedWorkspace(project: Project, server: BazelServerFacade, repoMapping: RepoMapping, taskId: TaskId): BazelResolvedWorkspace {
    val phasedSyncProject = server.workspaceBuildPhasedTargets(WorkspaceBuildTargetPhasedParams(taskId))
    if (phasedSyncProject.bazelStatus.isFatal()) {
      project.syncConsole.addDiagnosticMessage(
        taskId = taskId,
        message = BazelBackendBundle.message("console.task.sync.phase.first.fatal", phasedSyncProject.bazelStatus),
        severity = MessageEvent.Kind.ERROR,
      )
      throw ProjectSyncAbortException()
    }
    val phasedMapper = PhasedBazelProjectMapper(
      bazelPathsResolver = server.bazelPathsResolver,
      projectView = server.projectView,
    )
    val targets = phasedMapper.mapTargets(phasedSyncProject.modules)
    return BazelResolvedWorkspace(
      workspaceName = null,
      repoMapping = repoMapping,
      rootTargets = targets.map { it.key }.toSet(),
      targets = targets,
      bazelStatus = phasedSyncProject.bazelStatus,
      configurations = emptyMap(),
      queriedTargetLabels = phasedMapper.syncedTargetLabels(phasedSyncProject.modules)
        .takeIf { phasedSyncProject.bazelStatus == BazelStatus.SUCCESS },
    )
  }

  private fun BazelStatus.isFatal(): Boolean =
    when (this) {
      BazelStatus.SUCCESS, BazelStatus.BAD_COMMAND_LINE_ARGUMENTS, BazelStatus.BUILD_ERROR -> false
      BazelStatus.CANCEL, BazelStatus.OOM_ERROR, BazelStatus.FATAL_ERROR -> true
    }

  suspend fun fetchAspectWorkspace(
    project: Project,
    server: BazelServerFacade,
    repoMapping: RepoMapping,
    allKnownTargets: List<Label>?,
    build: Boolean,
    taskId: TaskId,
    selector: WorkspaceBuildTargetSelector,
  ): BazelResolvedWorkspace {
    reportIgnoredBazelBsp(project, taskId, server.bazelInfo.workspaceRoot)

    val syncProject =
      server.workspaceBuildTargets(WorkspaceBuildTargetParams(selector, build, allKnownTargets, repoMapping, taskId))

    val targets = project.syncConsole.withSubtask(
      subtaskId = taskId.subTask("process_target_info"),
      message = BazelBackendBundle.message("progress.title.process.workspace.targets"),
    ) {
      AspectBazelProjectMapper(project = project, server = server)
        .mapTargets(targetInfoPaths = syncProject.targetProtoPaths, build = build, taskId = taskId)
    }

    reportImportedNoIdeTargets(project, taskId, targets, server.projectView.dropNoIde)

    val extendedRepoMapping = extendRepoMapping(project, server, repoMapping, targets.map { it.id }, taskId, syncProject.moduleDefinions)

    return BazelResolvedWorkspace(
      workspaceName = targets.firstOrNull()?.workspaceName ?: "_main",
      repoMapping = extendedRepoMapping,
      rootTargets = syncProject.rootTargets,
      targets = targets,
      bazelStatus = syncProject.bazelStatus,
      configurations = syncProject.configurations,
    )
  }

  private fun reportImportedNoIdeTargets(
    project: Project,
    taskId: TaskId,
    targets: Collection<BuildTarget>,
    dropNoIde: Boolean,
  ) {
    val noIdeTargets = targets.filter { target -> Constants.NO_IDE in target.tags }
    if (noIdeTargets.isNotEmpty()) {
      if (dropNoIde) {
        project.syncConsole.addDiagnosticMessage(
          taskId, null, -1, -1,
          message = BazelBackendBundle.message("bazel.import.noide.droppedtargets", noIdeTargets.size, Constants.NO_IDE),
          description = noIdeTargets.joinToString(",", limit = 5) { it.id.toString() },
          MessageEvent.Kind.INFO,
        )
      }
      else {
        project.syncConsole.addDiagnosticMessage(
          taskId, null, -1, -1,
          message = BazelBackendBundle.message("bazel.import.noide.targets", noIdeTargets.size, Constants.NO_IDE),
          description = noIdeTargets.joinToString(",", limit = 5) {
            it.id.toString()
          },
          MessageEvent.Kind.WARNING,
        )
      }
    }
  }

  private fun reportIgnoredBazelBsp(project: Project, taskId: TaskId, workspaceRoot: Path) {
    val dotBazelBsp = workspaceRoot.resolve(Constants.DOT_BAZELBSP_DIR_NAME)
    if (BazelIgnoreService.getInstance(project).isIgnored(dotBazelBsp)) {
      project.syncConsole.addDiagnosticMessage(
        taskId, null, -1, -1,
        message = BazelBackendBundle.message("bazel.import.ignored.bazelbsp", dotBazelBsp, Constants.DOT_BAZELBSP_DIR_NAME),
        description = null,
        MessageEvent.Kind.ERROR,
      )
    }
  }
}
