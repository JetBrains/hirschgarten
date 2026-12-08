package org.jetbrains.bazel.server.connection

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import org.jetbrains.bazel.bazelrunner.BazelInfoService
import org.jetbrains.bazel.bazelrunner.BazelRunner
import org.jetbrains.bazel.commons.BazelInfo
import org.jetbrains.bazel.commons.BazelPathsResolver
import org.jetbrains.bazel.commons.FullBazelInfo
import org.jetbrains.bazel.config.BazelFeatureFlags
import org.jetbrains.bazel.config.BazelPluginBundle
import org.jetbrains.bazel.config.rootDir
import org.jetbrains.bazel.install.EnvironmentCreator
import org.jetbrains.bazel.languages.projectview.ProjectView
import org.jetbrains.bazel.languages.projectview.projectView
import org.jetbrains.bazel.server.BazelServerConnection
import org.jetbrains.bazel.server.BazelServerFacade
import org.jetbrains.bazel.server.BazelServerService
import org.jetbrains.bazel.server.bsp.BazelServerFacadeImpl
import org.jetbrains.bazel.server.bsp.managers.BazelBspAspectsManager
import org.jetbrains.bazel.server.snapshotBazelInfo
import org.jetbrains.bazel.server.sync.BspProjectMapper
import org.jetbrains.bazel.server.sync.ExecuteService
import org.jetbrains.bazel.server.sync.ProjectResolver
import org.jetbrains.bazel.server.sync.firstPhase.FirstPhaseProjectResolver
import org.jetbrains.bazel.sync.BazelOutFileHardLinks
import org.jetbrains.bazel.sync.environment.BazelApplicationContextService
import org.jetbrains.bazel.sync.workspace.DefaultOutputLocationResolver
import org.jetbrains.bazel.sync.workspace.mapper.normal.BazelOutputFileHardLinksService
import org.jetbrains.bazel.taskEvents.BazelTaskEventsService
import org.jetbrains.bsp.protocol.OutputLocationParser
import org.jetbrains.bsp.protocol.TaskId
import java.nio.file.Path

internal class DefaultBazelServerConnection(private val project: Project) : BazelServerConnection {
  private val workspaceRoot: Path = project.rootDir.toNioPath()
  private val environmentCreator = EnvironmentCreator(workspaceRoot)

  @Volatile
  private var lastBazelInfo: BazelInfo? = null

  override suspend fun <T> runWithServer(
    taskId: TaskId?,
    bazelInfo: BazelInfo?,
    task: suspend (server: BazelServerFacade) -> T,
  ): T {
    if (!TrustedProjects.isProjectTrusted(project))
      error(BazelPluginBundle.message("project.untrusted.bazel.not.run", project.name))

    // ensure `.bazelbsp` directory exists and functions
    environmentCreator.create()

    val projectView = project.projectView()
    val snapshotBazelInfo = project.snapshotBazelInfo(workspaceRoot)
    val serverBazelInfo = ConstructingBazelInfo(
      bazelInfo = bazelInfo
                  ?: snapshotBazelInfo
                  ?: lastBazelInfo
                  ?: BazelInfoService.getInstance(project).resolveBazelInfo(taskId),
      lastBazelBin = snapshotBazelInfo?.bazelBin ?: lastBazelInfo?.bazelBin,
    )
    return task(createServer(projectView, serverBazelInfo)).also {
      lastBazelInfo = serverBazelInfo.toFullBazelInfo()
    }
  }

  private suspend fun createServer(projectView: ProjectView, bazelInfo: ConstructingBazelInfo): BazelServerFacadeImpl {
    val taskEventsHandler = BazelTaskEventsService.getInstance(project)
    val bazelRunner = BazelRunner.create(project, taskEventsHandler, workspaceRoot, projectView)
    val bazelPathsResolver = BazelPathsResolver(bazelInfo)

    val outFileHardLinks = if (BazelFeatureFlags.hardLinkOutputFiles &&
                               !service<BazelApplicationContextService>().disableHardLinksOutputFiles)
      BazelOutputFileHardLinksService.getInstance(project).getHardLinks(bazelInfo)
    else
      BazelOutFileHardLinks.NONE

    val executeService =
      ExecuteService(
        project = project,
        workspaceRoot = workspaceRoot,
        taskEventsHandler = taskEventsHandler,
        bazelRunner = bazelRunner,
        projectView = projectView,
        bazelPathsResolver = bazelPathsResolver,
      )

    val bazelBspAspectsManager =
      BazelBspAspectsManager(
        workspaceRoot = workspaceRoot,
        executeService = executeService,
        bazelRelease = bazelInfo.release,
        onTargetBinDir = { bazelInfo.bazelBin = bazelInfo.execRoot.resolve(it) },
      )

    val projectResolver =
      ProjectResolver(
        bazelBspAspectsManager = bazelBspAspectsManager,
        projectView = projectView,
        bazelInfo = bazelInfo,
        bazelRunner = bazelRunner,
        bazelPathsResolver = bazelPathsResolver,
        taskEventsHandler = taskEventsHandler,
        project = project,
      )
    val firstPhaseProjectResolver =
      FirstPhaseProjectResolver(
        workspaceRoot = workspaceRoot,
        bazelRunner = bazelRunner,
        projectView = projectView,
        bazelInfo = bazelInfo,
      )

    val bspProjectMapper =
      BspProjectMapper(
        workspaceRoot = workspaceRoot,
        bazelRunner = bazelRunner,
        projectView = projectView,
        bazelPathsResolver = bazelPathsResolver,
      )

    return BazelServerFacadeImpl(
      bspMapper = bspProjectMapper,
      projectResolver = projectResolver,
      firstPhaseProjectResolver = firstPhaseProjectResolver,
      executeService = executeService,
      bazelRunner = bazelRunner,
      taskEventsHandler = taskEventsHandler,
      projectView = projectView,
      bazelInfo = bazelInfo,
      bazelPathsResolver = bazelPathsResolver,
      outFileHardLinks = outFileHardLinks,
      outputResolver = DefaultOutputLocationResolver.createHardlinkResolving(bazelInfo, outFileHardLinks),
      outputParser = OutputLocationParser(bazelPathsResolver, outFileHardLinks),
    )
  }
}

private val EMPTY_PATH = Path.of("")

/**
 * A [BazelInfo] that gets `bazel-bin` during the sync, because `bazel info bazel-bin` drops the analysis cache (BAZEL-2749).
 *
 * The empty build of a sync sets [bazelBin] from its BEP.
 * Before that, [bazelBin] is the value of [bazelInfo] when it is not empty, else [lastBazelBin].
 * A sync passes a [bazelInfo] with an empty `bazel-bin`.
 *
 * @param lastBazelBin the `bazel-bin` of the workspace snapshot or of the last server.
 * It keeps the value for a sync without an empty build, for example the first phase of a phased sync.
 */
private class ConstructingBazelInfo(
  private val bazelInfo: BazelInfo,
  private val lastBazelBin: Path? = null,
) : BazelInfo by bazelInfo {
  @Volatile
  private var computedBazelBin: Path? = null

  override var bazelBin: Path
    get() = knownBazelBin() ?: error("bazel-bin is not computed yet")
    set(value) {
      computedBazelBin = value
    }

  private fun knownBazelBin(): Path? =
    computedBazelBin
    ?: bazelInfo.bazelBin.takeIf { it != EMPTY_PATH }
    ?: lastBazelBin?.takeIf { it != EMPTY_PATH }

  /** The workspace snapshot keeps an empty `bazel-bin` when no build of the sync reported it. */
  override fun toFullBazelInfo(): FullBazelInfo =
    bazelInfo.toFullBazelInfo().copy(bazelBin = knownBazelBin() ?: EMPTY_PATH)
}

internal class BazelServerServiceImpl(project: Project) : BazelServerService {
  override val connection: BazelServerConnection by lazy { DefaultBazelServerConnection(project) }
}
