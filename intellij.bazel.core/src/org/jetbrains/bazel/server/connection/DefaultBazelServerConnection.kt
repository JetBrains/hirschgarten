package org.jetbrains.bazel.server.connection

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import org.jetbrains.bazel.bazelrunner.BazelInfoService
import org.jetbrains.bazel.bazelrunner.BazelRunner
import org.jetbrains.bazel.commons.BazelInfo
import org.jetbrains.bazel.commons.BazelPathsResolver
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

internal class DefaultBazelServerConnection(private val project: Project) : BazelServerConnection {
  private val workspaceRoot = project.rootDir.toNioPath()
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
    val serverBazelInfo = bazelInfo
                          ?: project.snapshotBazelInfo(workspaceRoot)
                          ?: lastBazelInfo
                          ?: BazelInfoService.getInstance(project).resolveBazelInfo(taskId)
    lastBazelInfo = serverBazelInfo
    return task(createServer(projectView, serverBazelInfo))
  }

  private suspend fun createServer(projectView: ProjectView, bazelInfo: BazelInfo): BazelServerFacadeImpl {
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

internal class BazelServerServiceImpl(project: Project) : BazelServerService {
  override val connection: BazelServerConnection by lazy { DefaultBazelServerConnection(project) }
}
