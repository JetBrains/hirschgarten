package org.jetbrains.bazel.sync.task

import com.intellij.build.events.EventResult
import com.intellij.build.events.MessageEvent
import com.intellij.build.events.impl.FailureResultImpl
import com.intellij.build.events.impl.SkippedResultImpl
import com.intellij.build.events.impl.SuccessResultImpl
import com.intellij.diagnostic.rethrowControlFlowException
import com.intellij.ide.SaveAndSyncHandler
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.internal.statistic.StructuredIdeActivity
import com.intellij.openapi.application.edtWriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.components.serviceAsync
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.IncompleteDependenciesService
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.UnindexedFilesScannerExecutor
import com.intellij.openapi.vfs.findDirectory
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.platform.diagnostic.telemetry.helpers.use
import com.intellij.platform.diagnostic.telemetry.helpers.useWithScope
import com.intellij.platform.ide.progress.withBackgroundProgress
import com.intellij.platform.util.progress.SequentialProgressReporter
import com.intellij.platform.util.progress.reportSequentialProgress
import com.intellij.platform.workspace.storage.MutableEntityStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.action.saveAllFiles
import org.jetbrains.bazel.bazelrunner.BazelInfoResolver
import org.jetbrains.bazel.commons.constants.Constants
import org.jetbrains.bazel.config.BazelBackendBundle
import org.jetbrains.bazel.config.rootDir
import org.jetbrains.bazel.coroutines.BazelCoroutineService
import org.jetbrains.bazel.fus.BazelSyncCollector
import org.jetbrains.bazel.commons.RepoMapping
import org.jetbrains.bazel.commons.getLocalRepositories
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.performance.bspTracer
import org.jetbrains.bazel.progress.isolateSubtaskFailure
import org.jetbrains.bazel.progress.syncConsole
import org.jetbrains.bazel.progress.withSubtask
import org.jetbrains.bazel.run.task.BazelBuildTaskListener
import org.jetbrains.bazel.server.BazelServerFacade
import org.jetbrains.bazel.server.BazelServerService
import org.jetbrains.bazel.sync.ProjectPostSyncHook
import org.jetbrains.bazel.sync.ProjectPreSyncHook
import org.jetbrains.bazel.sync.ProjectSyncAbortException
import org.jetbrains.bazel.sync.ProjectSyncCompletionResult
import org.jetbrains.bazel.sync.ProjectSyncHook.ProjectSyncHookEnvironment
import org.jetbrains.bazel.sync.ProjectSyncOutcome
import org.jetbrains.bazel.sync.ProjectSyncScope
import org.jetbrains.bazel.sync.SyncWorkspaceUpdate
import org.jetbrains.bazel.sync.SyncWorkspaceUpdater
import org.jetbrains.bazel.sync.projectPostSyncHooks
import org.jetbrains.bazel.sync.projectPreSyncHooks
import org.jetbrains.bazel.sync.projectStructure.ProjectModelApplicationTask
import org.jetbrains.bazel.sync.projectSyncHooks
import org.jetbrains.bazel.sync.status.SyncAlreadyInProgressException
import org.jetbrains.bazel.sync.status.SyncStatusService
import org.jetbrains.bazel.sync.workspace.importer.WorkspaceEnvironmentCapabilities
import org.jetbrains.bazel.sync.workspace.importer.WorkspaceImporterHelper
import org.jetbrains.bazel.sync.workspace.persistence.WorkspaceSnapshotService
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceSnapshot
import org.jetbrains.bazel.target.TargetStorage
import org.jetbrains.bazel.taskEvents.BazelTaskEventsService
import org.jetbrains.bsp.protocol.TaskGroupId
import org.jetbrains.bsp.protocol.TaskId
import org.jetbrains.bsp.protocol.WorkspaceDirectoriesResult
import java.util.concurrent.CancellationException
import kotlin.collections.map
import kotlin.random.Random

private val log = logger<ProjectSyncTask>()

/**
 * Runs one sync of [project] with [scope] as one task of the sync console.
 *
 * A phased sync has two phases in one task, one server and one `bazel info` call.
 * The first phase loads the target structure with `bazel query`.
 * The second phase runs the aspect sync, which can build the project and download the dependencies.
 * Each phase shows a subtree in the sync console, applies the project model and runs the sync hooks and the post-sync hooks.
 * The hooks get the [SyncPhase] that runs them.
 * The indexing pauses only while a phase updates the project model, so the indexing of the first project model runs during the second phase.
 * A fatal Bazel failure in the first phase stops the sync. After another failure of the first phase, the second phase runs.
 *
 * Only a [ProjectSyncScope.Full] sync can be phased. Each other sync has the second phase only. Its indexing pauses during the whole sync.
 */
@ApiStatus.Internal
class ProjectSyncTask(
  private val project: Project,
  private val scope: ProjectSyncScope,
  private val onSyncTaskStarted: (TaskId) -> Unit = {},
) {
  suspend fun sync(): ProjectSyncOutcome {
    if (!TrustedProjects.isProjectTrusted(project))
      return ProjectSyncOutcome(ProjectSyncCompletionResult.SKIPPED, null)

    FileDocumentManager.getInstance().saveAllDocuments()
    // Only a [ProjectSyncScope.Full] sync can be phased, because it replaces the snapshot.
    // Each other scope adds targets to the existing snapshot, so it runs the aspect phase only.
    val phased = scope is ProjectSyncScope.Full && scope.phased
    return bspTracer.spanBuilder("bsp.sync.project.ms").setAttribute("project.name", project.name).useWithScope {
      runSyncTask(phased)
    }.toOutcome()
  }

  @Suppress("IncorrectCancellationExceptionHandling")
  private suspend fun runSyncTask(phased: Boolean): ProjectSyncResult {
    val syncConsole = project.syncConsole
    val taskId = TaskGroupId("sync-${project.name}-${Random.nextBytes(8).toHexString()}").task("project-sync")

    try {
      project.serviceAsync<SyncStatusService>().startSync()
    }
    catch (_: SyncAlreadyInProgressException) {
      val logPhase = if (phased) SyncPhase.FIRST else SyncPhase.SECOND
      BazelSyncCollector.logSyncSkipped(project, scope, logPhase, buildProject(logPhase))
      return ProjectSyncResult(ProjectSyncCompletionResult.SKIPPED)
    }

    onSyncTaskStarted(taskId)

    // The status service publishes this result to everyone who waits for the end of the sync.
    var endResult = ProjectSyncResult(ProjectSyncCompletionResult.FAILURE)
    try {
      log.info("Starting a Bazel sync: $scope")

      try {
        val taskListener = BazelBuildTaskListener(syncConsole)
        BazelTaskEventsService.getInstance(project).saveListener(taskId.taskGroupId, taskListener)

        val syncJob = BazelCoroutineService.getInstance(project).startAsync(lazy = true) {
          doSync(taskId, phased)
        }

        syncConsole.startTask(
          taskId = taskId,
          title = if (phased)
            BazelBackendBundle.message("console.task.phased.sync.title")
          else
            BazelBackendBundle.message("console.task.sync.title"),
          message = BazelBackendBundle.message("console.task.sync.in.progress"),
          cancelAction = {
            SyncStatusService.getInstance(project).cancel()
            syncJob.cancel()
          },
          redoAction = { ProjectSyncTask(project, scope, onSyncTaskStarted).sync() },
        )

        val syncResult = syncJob.await()
        when (syncResult.completionResult) {
          ProjectSyncCompletionResult.FAILURE -> {
            val failureCause = syncResult.failureCause
            failureCause?.let { log.error("Error syncing project", it) }
            // distinguish a thrown error mid-sync from a clean run that resolved no targets
            val message =
              if (failureCause != null) BazelBackendBundle.message("console.task.sync.failed")
              else BazelBackendBundle.message("console.task.sync.fatalfailure")
            syncConsole.finishTask(
              taskId,
              message,
              failureCause?.let(::FailureResultImpl) ?: FailureResultImpl(),
            )
          }

          ProjectSyncCompletionResult.PARTIAL_SUCCESS -> {
            syncConsole.addDiagnosticMessage(
              taskId,
              null, -1, -1,
              message = BazelBackendBundle.message("console.task.sync.partialsuccess"),
              description = null,
              MessageEvent.Kind.WARNING,
            )
            syncConsole.finishTask(
              taskId,
              BazelBackendBundle.message("console.task.sync.partialsuccess"),
              SuccessResultImpl(true),
            )
          }

          ProjectSyncCompletionResult.SUCCESS -> {
            syncConsole.finishTask(
              taskId,
              BazelBackendBundle.message("console.task.sync.success"),
            )
          }

          ProjectSyncCompletionResult.CANCELLED -> {
            syncConsole.finishTask(
              taskId,
              BazelBackendBundle.message("console.task.sync.cancelled"),
              SkippedResultImpl(),
            )
          }

          ProjectSyncCompletionResult.SKIPPED -> Unit
        }
        endResult = syncResult
        return syncResult
      }
      finally {
        BazelTaskEventsService.getInstance(project).removeListener(taskId.taskGroupId)
      }
    }
    catch (e: CancellationException) {
      endResult = ProjectSyncResult(ProjectSyncCompletionResult.CANCELLED, failureCause = e)
      syncConsole.finishTask(
        taskId,
        BazelBackendBundle.message("console.task.sync.cancelled"),
        SkippedResultImpl(),
      )
      return endResult
    }
    catch (e: Exception) {
      endResult = ProjectSyncResult(ProjectSyncCompletionResult.FAILURE, failureCause = e)
      log.error("Error syncing project", e)
      syncConsole.finishTask(
        taskId,
        BazelBackendBundle.message("console.task.sync.failed"),
        FailureResultImpl(e),
      )
      return endResult
    }
    finally {
      SyncStatusService.getInstance(project).finishSync(endResult.toOutcome())
    }
  }

  private suspend fun preSync() {
    log.debug("Running pre sync tasks")
    saveAllFiles()
    clearSyntheticTargets()
  }

  private suspend fun clearSyntheticTargets() {
    edtWriteAction {
      project.rootDir.findDirectory(Constants.DOT_BAZELBSP_DIR_NAME)
        ?.findDirectory("synthetic_targets")
        ?.children
        ?.forEach { it.delete(this) }
    }
  }

  @Suppress("IncorrectCancellationExceptionHandling")
  private suspend fun doSync(taskId: TaskId, phased: Boolean): ProjectSyncResult {
    val phaseLog = SyncPhaseLog(if (phased) SyncPhase.FIRST else SyncPhase.SECOND)
    val saveAndSyncHandler = serviceAsync<SaveAndSyncHandler>()
    var syncResult = ProjectSyncResult(ProjectSyncCompletionResult.FAILURE)
    val result = try {
      preSync()
      saveAndSyncHandler.withDisabledAutoSave {
        withBackgroundProgress(project, BazelBackendBundle.message("background.progress.syncing.project"), true) {
          reportSequentialProgress { progressReporter ->
            syncResult = executeSync(progressReporter, taskId, phased, phaseLog)
          }
        }
      }
      saveAndSyncHandler.scheduleProjectSave(project = project)
      syncResult
    }
    catch (e: CancellationException) {
      syncResult.copy(completionResult = ProjectSyncCompletionResult.CANCELLED, failureCause = e)
    }
    catch (_: ProjectSyncAbortException) {
      syncResult.copy(completionResult = ProjectSyncCompletionResult.FAILURE)
    }
    catch (e: Exception) {
      syncResult.copy(completionResult = ProjectSyncCompletionResult.FAILURE, failureCause = e)
    }
    return phaseLog.finish(result)
  }

  /**
   * Runs the pre-sync hooks, gets the [org.jetbrains.bazel.commons.BazelInfo] and creates the server once.
   * Then it runs the phases of the sync with this server.
   */
  private suspend fun executeSync(
    progressReporter: SequentialProgressReporter,
    taskId: TaskId,
    phased: Boolean,
    phaseLog: SyncPhaseLog,
  ): ProjectSyncResult {
    var phaseStarted = false
    try {
      executePreSyncHooks(progressReporter, taskId)

      val connection = BazelServerService.getInstance(project).connection
      val bazelInfo = BazelInfoResolver.getInstance(project).resolveBazelInfo(taskId, queryBazelBin = false)
      return connection.runWithServer(taskId, bazelInfo) { server ->
        reportServerWarnings(server, taskId)
        phaseStarted = true
        server.withOutFileHardLinksSync(progressReporter, taskId) {
          if (phased) {
            executePhasedSync(progressReporter, taskId, server, phaseLog)
          }
          else {
            withPostSyncHooks(progressReporter, taskId, SyncPhase.SECOND) {
              executeSyncPhase(progressReporter, taskId, server, SyncPhase.SECOND, phaseLog)
            }
          }
        }
      }
    }
    finally {
      // Each phase runs the post-sync hooks. A sync that stops before its first phase runs the hooks of the second phase here.
      if (!phaseStarted) {
        executePostSyncHooks(
          progressReporter = progressReporter,
          taskId = taskId,
          projectModelUpdated = false,
          phase = SyncPhase.SECOND,
        )
      }
    }
  }

  /**
   * Runs [action], which runs one phase, and then the post-sync hooks of [phase], also when [action] throws.
   */
  private suspend fun withPostSyncHooks(
    progressReporter: SequentialProgressReporter,
    taskId: TaskId,
    phase: SyncPhase,
    action: suspend () -> ProjectSyncResult,
  ): ProjectSyncResult {
    var result: ProjectSyncResult? = null
    try {
      return action().also { result = it }
    }
    finally {
      executePostSyncHooks(
        progressReporter = progressReporter,
        taskId = taskId,
        projectModelUpdated = result?.isProjectModelUpdated() == true,
        phase = phase,
      )
    }
  }

  /** A phase applies the project model when it succeeds, also partially. */
  private fun ProjectSyncResult.isProjectModelUpdated(): Boolean =
    when (completionResult) {
      ProjectSyncCompletionResult.SUCCESS, ProjectSyncCompletionResult.PARTIAL_SUCCESS -> true
      ProjectSyncCompletionResult.FAILURE, ProjectSyncCompletionResult.CANCELLED, ProjectSyncCompletionResult.SKIPPED -> false
    }

  private fun reportServerWarnings(server: BazelServerFacade, taskId: TaskId) {
    server.bazelInfo.release.deprecated()?.let { deprecated ->
      project.syncConsole.addDiagnosticMessage(
        taskId = taskId,
        message = BazelBackendBundle.message("progress.text.sync.might.give.incomplete.results", deprecated),
        severity = MessageEvent.Kind.WARNING,
      )
    }

    if (!server.bazelInfo.isConfigurationSupportEnabled) {
      project.syncConsole.addDiagnosticMessage(
        taskId = taskId,
        message = BazelBackendBundle.message("console.task.sync.configurations.unsupported"),
        severity = MessageEvent.Kind.WARNING,
      )
    }
  }

  /**
   * Runs the first phase and then the second phase, each in its own subtask. The second phase gives the result of the sync.
   *
   * A fatal Bazel failure of the first phase throws [ProjectSyncAbortException], which stops the sync.
   * Then the post-sync hooks of the second phase run without a project model update, so each sync ends with them.
   * The second phase runs after each other failure of the first phase, because the aspect sync can still give a correct project model.
   */
  private suspend fun executePhasedSync(
    progressReporter: SequentialProgressReporter,
    taskId: TaskId,
    server: BazelServerFacade,
    phaseLog: SyncPhaseLog,
  ): ProjectSyncResult {
    var syncStopped = true
    val firstPhaseResult = try {
      withPhaseSubtask(taskId, SyncPhase.FIRST) { phaseTaskId ->
        withPostSyncHooks(progressReporter, phaseTaskId, SyncPhase.FIRST) {
          try {
            executeSyncPhase(progressReporter, phaseTaskId, server, SyncPhase.FIRST, phaseLog)
          }
          catch (e: Exception) {
            rethrowControlFlowException(e)
            log.warn("The first phase of the sync failed", e)
            ProjectSyncResult(ProjectSyncCompletionResult.FAILURE, failureCause = e)
          }
        }
      }.also { syncStopped = false }
    }
    finally {
      if (syncStopped) {
        executePostSyncHooks(progressReporter = progressReporter, taskId = taskId, projectModelUpdated = false, phase = SyncPhase.SECOND)
      }
    }
    phaseLog.startSecondPhase(firstPhaseResult)

    val incompleteState = edtWriteAction {
      project.service<IncompleteDependenciesService>().enterIncompleteState(this@ProjectSyncTask)
    }
    try {
      return withPhaseSubtask(taskId, SyncPhase.SECOND) { phaseTaskId ->
        withPostSyncHooks(progressReporter, phaseTaskId, SyncPhase.SECOND) {
          executeSyncPhase(progressReporter, phaseTaskId, server, SyncPhase.SECOND, phaseLog)
        }
      }
    }
    finally {
      withContext(NonCancellable) {
        edtWriteAction { incompleteState.finish() }
      }
    }
  }

  /**
   * Runs [action] in the subtask of [phase].
   * When [action] throws, the subtask stays open, and the end of the sync task finishes it with the result of the sync.
   */
  private suspend fun withPhaseSubtask(
    taskId: TaskId,
    phase: SyncPhase,
    action: suspend (phaseTaskId: TaskId) -> ProjectSyncResult,
  ): ProjectSyncResult {
    val phaseTaskId = taskId.subTask("sync-phase-${phase.name.lowercase()}")
    val title = when (phase) {
      SyncPhase.FIRST -> BazelBackendBundle.message("console.task.sync.phase.first")
      SyncPhase.SECOND -> BazelBackendBundle.message("console.task.sync.phase.second")
    }
    project.syncConsole.startSubtask(phaseTaskId, title)
    val result = action(phaseTaskId)
    project.syncConsole.finishSubtask(phaseTaskId, result = result.toEventResult())
    return result
  }

  private fun ProjectSyncResult.toEventResult(): EventResult =
    when (completionResult) {
      ProjectSyncCompletionResult.SUCCESS -> SuccessResultImpl()
      ProjectSyncCompletionResult.PARTIAL_SUCCESS -> SuccessResultImpl(true)
      ProjectSyncCompletionResult.FAILURE -> failureCause?.let(::FailureResultImpl) ?: FailureResultImpl()
      ProjectSyncCompletionResult.CANCELLED, ProjectSyncCompletionResult.SKIPPED -> SkippedResultImpl()
    }

  /** The first phase never builds the project. */
  private fun buildProject(phase: SyncPhase): Boolean =
    when (phase) {
      SyncPhase.FIRST -> false
      SyncPhase.SECOND -> scope.build
    }

  /**
   * Resolves the workspace of [phase], runs the sync hooks and applies the project model.
   * The caller runs the post-sync hooks.
   */
  private suspend fun executeSyncPhase(
    progressReporter: SequentialProgressReporter,
    taskId: TaskId,
    server: BazelServerFacade,
    phase: SyncPhase,
    phaseLog: SyncPhaseLog,
  ): ProjectSyncResult {
    val buildProject = buildProject(phase)
    val storage = MutableEntityStorage.create()

    val syncWorkspace: SyncWorkspaceUpdate = phaseLog.durations.trackSyncPhase(ProjectSyncPhase.COLLECT_PROJECT_DETAILS) {
      bspTracer.spanBuilder("collect.project.details.ms").use {
        project.syncConsole.withSubtask(
          subtaskId = taskId.subTask("base-project-sync-subtask-id"),
          message = if (buildProject)
            BazelBackendBundle.message("console.task.base.build.sync")
          else
            BazelBackendBundle.message("console.task.base.sync"),
        ) { subtaskId ->
          val context = SyncWorkspaceContext(
            phase = phase,
            buildProject = buildProject,
            allKnownTargets = allKnownTargets,
            knownRepoMapping = knownRepoMapping,
            server = server,
            taskId = subtaskId,
          )

          // the only snapshot update of the pipeline: the provider infers the effective scope, resolves
          // and derives the new snapshot, all against the very same base snapshot
          val workspaceUpdate = project.service<WorkspaceSnapshotService>()
            .update { previous ->
              val syncUpdate = SyncWorkspaceUpdater(project).update(scope, previous, context)
              syncUpdate.snapshot to syncUpdate
            }
            .second
          project.service<TargetStorage>().awaitLoaded() // sync caches
          workspaceUpdate
        }
      }
    }

    // If this bazel build fails, we still want the sync hooks to be executed.
    // A fatal resolve republished the previous snapshot, so nothing was synced, and it must not be counted
    if (syncWorkspace.status == SyncWorkspaceStatus.FATAL) {
      return ProjectSyncResult(ProjectSyncCompletionResult.FAILURE)
    }

    val workspaceSnapshot = syncWorkspace.snapshot
    val syncedTargets = workspaceSnapshot.targets.allTargetInfos().toList()
    if (phase == SyncPhase.FIRST) {
      // the snapshot leaves out the targets of an unsupported kind, such as an alias, so the aspect phase gets the query result
      allKnownTargets = syncWorkspace.queriedTargetLabels
      knownRepoMapping = workspaceSnapshot.repoMapping
    }

    markOuterRepositoriesDirty(workspaceSnapshot)

    val importerHelper = WorkspaceImporterHelper(
      project = project,
      taskConsole = project.syncConsole,
      progressReporter = progressReporter,
      builder = storage,
      outputResolver = server.outputResolver,
      outputParser = server.outputParser,
      outFileHardLinks = server.outFileHardLinks,
      WorkspaceEnvironmentCapabilities(supportSdkTable = true),
      server = server,
    )
    importerHelper.invoke(progressReporter, workspaceSnapshot, taskId)

    project.syncConsole.withSubtask(
      reporter = progressReporter,
      subtaskId = taskId.subTask("sync-hooks"),
      text = BazelBackendBundle.message("console.task.execute.sync.hooks"),
    ) { subtaskId ->
      // the first phase that gets here computes the directories, because the second phase uses the repo mapping of the first phase
      if (workspaceDirectories == null) {
        workspaceDirectories = project.syncConsole.isolateSubtaskFailure(subtaskId) {
          server.workspaceDirectories(workspaceSnapshot.repoMapping, subtaskId)
        }
      }
      val environment =
        ProjectSyncHookEnvironment(
          project = project,
          server = server,
          diff = storage,
          taskId = subtaskId,
          progressReporter = progressReporter,
          syncScope = syncWorkspace.scope,
          snapshot = workspaceSnapshot,
          phase = phase,
          workspaceDirectories = workspaceDirectories,
        )
      project.projectSyncHooks.forEachSubtask(subtaskId) {
        it.onSync(environment)
      }
    }

    updateProjectModel(
      progressReporter = progressReporter,
      taskId = taskId,
      server = server,
      storage = storage,
      importerHelper = importerHelper,
      snapshot = workspaceSnapshot,
      phase = phase,
      phaseLog = phaseLog,
    )

    if (phase == SyncPhase.SECOND && syncWorkspace.scope is ProjectSyncScope.Full) {
      fullProjectModelUpdated = true
    }
    return ProjectSyncResult(
      completionResult = if (syncWorkspace.status == SyncWorkspaceStatus.PARTIAL)
        ProjectSyncCompletionResult.PARTIAL_SUCCESS
      else
        ProjectSyncCompletionResult.SUCCESS,
      statistics = ProjectSyncStatistics(
        resolvedTargetCount = syncedTargets.size,
        targetLanguageClasses = syncedTargets.map { it.kind.languageClasses },
        importerDurations = importerHelper.timePerImporter,
      )
    )
  }


  /**
   * Marks the VFS of the local repositories outside the project root as dirty, such as a `local_path_override`.
   * The file watcher can miss changes there, so this makes the next refresh of a directory there read it from the disk.
   * The sync does not refresh the VFS itself. Each importer refreshes the directories that it reads.
   */
  private suspend fun markOuterRepositoriesDirty(snapshot: WorkspaceSnapshot) {
    val projectRoot = project.rootDir.toNioPath()
    val paths = snapshot.repoMapping.getLocalRepositories().localRepositories.values
      .map { projectRoot.resolve(it).normalize() }
      .filterNot { it.startsWith(projectRoot) }
      .distinct()
    val outerRepositories = withContext(Dispatchers.IO) {
      paths.mapNotNull { VirtualFileManager.getInstance().refreshAndFindFileByNioPath(it) }
    }
    VfsUtil.markDirty(/* recursive = */ true, /* reloadChildren = */ false, *outerRepositories.toTypedArray())
  }

  /**
   * Runs [action], which runs all phases of the sync, in one hard-link session of [BazelServerFacade.outFileHardLinks].
   * The cleanup at the end deletes the hard links that the sync did not use, but only when the sync applied a full project model
   * in the aspect phase. The query phase uses almost no hard links, so a cleanup after it would delete the hard links of the previous sync.
   * The post-sync hooks of the last phase run before the cleanup.
   * The cleanup also runs in a cancelled sync, so the hard-link session always ends.
   */
  private suspend fun <T> BazelServerFacade.withOutFileHardLinksSync(
    progressReporter: SequentialProgressReporter,
    taskId: TaskId,
    action: suspend () -> T,
  ): T {
    fullProjectModelUpdated = false
    outFileHardLinks.onBeforeSync()
    try {
      return action()
    }
    finally {
      withContext(NonCancellable) {
        project.syncConsole.withSubtask(
          reporter = progressReporter,
          subtaskId = taskId.subTask("clean-up-hard-links"),
          text = BazelBackendBundle.message("console.task.clean.up.hard.links"),
        ) {
          outFileHardLinks.onAfterSync(fullProjectModelUpdated)
        }
      }
    }
  }

  private suspend fun executePreSyncHooks(
    progressReporter: SequentialProgressReporter,
    taskId: TaskId,
  ) {
    project.syncConsole.withSubtask(
      reporter = progressReporter,
      subtaskId = taskId.subTask("pre-sync-hooks"),
      text = BazelBackendBundle.message("console.task.execute.pre.sync.hooks"),
    ) { subtaskId ->
      val environment =
        ProjectPreSyncHook.ProjectPreSyncHookEnvironment(
          project = project,
          taskId = subtaskId,
          progressReporter = progressReporter,
        )

      project.projectPreSyncHooks.forEachSubtask(subtaskId) {
        it.onPreSync(environment)
      }
    }
  }

  // remember from first phase to second phase for proper sharding
  private var allKnownTargets: List<Label>? = null

  // remember from first phase to second phase to fetch the repo mapping once per sync
  private var knownRepoMapping: RepoMapping? = null

  // remember from first phase to second phase to run the buildfiles query once per sync
  private var workspaceDirectories: WorkspaceDirectoriesResult? = null

  // the aspect phase applied the project model of a full sync, so the hard links that the sync did not use can be deleted
  private var fullProjectModelUpdated: Boolean = false

  /**
   * Applies [storage] to the project model while the scanning and the indexing of the project are paused.
   * The indexing continues during the other steps of the sync.
   * The hard links, the project model and the SDKs of the importers change the indexable files, so all of them run in the pause.
   * Only the aspect phase makes the hard links visible in the VFS. The query phase creates no hard links,
   * so a refresh of the cache directory in that phase finds no change.
   */
  private suspend fun updateProjectModel(
    progressReporter: SequentialProgressReporter,
    taskId: TaskId,
    server: BazelServerFacade,
    storage: MutableEntityStorage,
    importerHelper: WorkspaceImporterHelper,
    snapshot: WorkspaceSnapshot,
    phase: SyncPhase,
    phaseLog: SyncPhaseLog,
  ) {
    val activityName = BazelBackendBundle.message("console.task.sync.activity.name", Constants.BAZEL_DISPLAY_NAME)
    UnindexedFilesScannerExecutor.getInstance(project).suspendScanningAndIndexingThenExecute(activityName) {
      if (phase == SyncPhase.SECOND) {
        server.outFileHardLinks.onBeforeProjectModelUpdate()
      }
      phaseLog.durations.trackSyncPhase(ProjectSyncPhase.APPLY_PROJECT_MODEL) {
        project.syncConsole.withSubtask(
          reporter = progressReporter,
          subtaskId = taskId.subTask("apply-changes"),
          text = BazelBackendBundle.message("console.task.apply.changes"),
        ) { subtaskId ->
          ProjectModelApplicationTask(
            project = project,
            taskId = subtaskId
          ).apply(storage)
        }
        importerHelper.invokeLate(progressReporter, snapshot, taskId)
      }
    }
  }

  private suspend fun executePostSyncHooks(
    progressReporter: SequentialProgressReporter,
    taskId: TaskId,
    projectModelUpdated: Boolean,
    phase: SyncPhase,
  ) {
    project.syncConsole.withSubtask(
      reporter = progressReporter,
      subtaskId = taskId.subTask("post-sync-hooks"),
      text = BazelBackendBundle.message("console.task.execute.post.sync.hooks"),
    ) { subtaskId ->
      val environment =
        ProjectPostSyncHook.ProjectPostSyncHookEnvironment(
          project = project,
          taskId = subtaskId,
          progressReporter = progressReporter,
          projectModelUpdated = projectModelUpdated,
          phase = phase,
        )

      project.projectPostSyncHooks.forEachSubtask(subtaskId) {
        it.onPostSync(environment)
      }
    }
  }

  private suspend fun <T> List<T>.forEachSubtask(taskId: TaskId, action: suspend (T) -> Unit) {
    forEach { item -> project.syncConsole.isolateSubtaskFailure(taskId) { action(item) } }
  }

  private suspend fun <T> MutableMap<ProjectSyncPhase, Long>.trackSyncPhase(phase: ProjectSyncPhase, action: suspend () -> T): T {
    val startedAt = System.currentTimeMillis()
    try {
      return action()
    }
    finally {
      merge(phase, System.currentTimeMillis() - startedAt, Long::plus)
    }
  }

  /** Logs one FUS sync activity for each phase. A phased sync logs the first phase, and then the second phase. */
  private inner class SyncPhaseLog(phase: SyncPhase) {
    /** The duration of each step of the current phase, in milliseconds. */
    val durations: MutableMap<ProjectSyncPhase, Long> = mutableMapOf()

    private var activity: StructuredIdeActivity = start(phase)

    fun startSecondPhase(firstPhaseResult: ProjectSyncResult) {
      finish(firstPhaseResult)
      durations.clear()
      activity = start(SyncPhase.SECOND)
    }

    /** Logs the end of the current phase, and returns [result] with the durations of its steps. */
    fun finish(result: ProjectSyncResult): ProjectSyncResult =
      result.withPhaseDurations(durations).also { BazelSyncCollector.logSyncFinished(project, activity, it) }

    private fun start(phase: SyncPhase): StructuredIdeActivity =
      BazelSyncCollector.logSyncStarted(project, scope, phase, buildProject(phase))
  }
}
