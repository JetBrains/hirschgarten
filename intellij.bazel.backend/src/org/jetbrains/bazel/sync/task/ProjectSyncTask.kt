package org.jetbrains.bazel.sync.task

import com.intellij.build.events.MessageEvent
import com.intellij.build.events.impl.FailureResultImpl
import com.intellij.build.events.impl.SkippedResultImpl
import com.intellij.build.events.impl.SuccessResultImpl
import com.intellij.ide.SaveAndSyncHandler
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.application.edtWriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.components.serviceAsync
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.IncompleteDependenciesService
import com.intellij.openapi.project.IncompleteDependenciesService.IncompleteDependenciesAccessToken
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.UnindexedFilesScannerExecutor
import com.intellij.openapi.vfs.findDirectory
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.RefreshQueue
import com.intellij.platform.diagnostic.telemetry.helpers.use
import com.intellij.platform.diagnostic.telemetry.helpers.useWithScope
import com.intellij.platform.ide.progress.withBackgroundProgress
import com.intellij.platform.util.progress.SequentialProgressReporter
import com.intellij.platform.util.progress.reportSequentialProgress
import com.intellij.platform.workspace.storage.MutableEntityStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.action.saveAllFiles
import org.jetbrains.bazel.bazelrunner.BazelInfoService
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
import org.jetbrains.bazel.sync.BazelOutFileHardLinksState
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
import java.util.concurrent.CancellationException
import kotlin.collections.map
import kotlin.random.Random

private val log = logger<ProjectSyncTask>()

@ApiStatus.Internal
class ProjectSyncTask(
  private val project: Project,
  private val scope: ProjectSyncScope,
  private val onSyncTaskStarted: (TaskId) -> Unit = {},
) {
  suspend fun sync(): ProjectSyncOutcome =
    when (scope) {
      is ProjectSyncScope.Full ->
        if (scope.phased) {
          phasedSync(buildProject = scope.build)
        }
        else {
          syncPhase(SyncPhase.SECOND, buildProject = scope.build)
        }

      else -> syncPhase(SyncPhase.SECOND, buildProject = scope.build)
    }.toOutcome()

  private suspend fun phasedSync(buildProject: Boolean): ProjectSyncResult {
    var incompleteState: IncompleteDependenciesAccessToken? = null
    try {
      val firstPhaseResult = syncPhase(SyncPhase.FIRST, false)
      if (firstPhaseResult.completionResult == ProjectSyncCompletionResult.CANCELLED ||
          firstPhaseResult.completionResult == ProjectSyncCompletionResult.SKIPPED) {
        return firstPhaseResult
      }
      incompleteState =
        edtWriteAction {
          project.service<IncompleteDependenciesService>().enterIncompleteState(this)
        }

      return syncPhase(SyncPhase.SECOND, buildProject)
    }
    finally {
      if (incompleteState != null) {
        edtWriteAction { incompleteState.finish() }
      }
    }
  }

  private suspend fun syncPhase(phase: SyncPhase, buildProject: Boolean): ProjectSyncResult {
    if (!TrustedProjects.isProjectTrusted(project))
      return ProjectSyncResult(ProjectSyncCompletionResult.SKIPPED)

    FileDocumentManager.getInstance().saveAllDocuments()
    return bspTracer.spanBuilder("bsp.sync.project.ms").setAttribute("project.name", project.name).useWithScope {
      runSyncTask(phase, buildProject)
    }
  }

  @Suppress("IncorrectCancellationExceptionHandling")
  private suspend fun runSyncTask(phase: SyncPhase, buildProject: Boolean): ProjectSyncResult {
    val syncConsole = project.syncConsole
    val taskId = TaskGroupId("sync-${project.name}-${Random.nextBytes(8).toHexString()}").task("project-sync")

    try {
      project.serviceAsync<SyncStatusService>().startSync()
    }
    catch (_: SyncAlreadyInProgressException) {
      BazelSyncCollector.logSyncSkipped(project, scope, phase, buildProject)
      return ProjectSyncResult(ProjectSyncCompletionResult.SKIPPED)
    }

    onSyncTaskStarted(taskId)

    // The status service publishes this result to everyone who waits for the end of the sync.
    var endResult = ProjectSyncResult(ProjectSyncCompletionResult.FAILURE)
    try {
      log.debug("Starting sync project task")

      try {
        val taskListener = BazelBuildTaskListener(syncConsole)
        BazelTaskEventsService.getInstance(project).saveListener(taskId.taskGroupId, taskListener)

        val syncJob = BazelCoroutineService.getInstance(project).startAsync(lazy = true) {
          BazelSyncCollector.logSync(project, scope, phase, buildProject) {
            doSync(taskId, phase, buildProject)
          }
        }

        syncConsole.startTask(
          taskId = taskId,
          title = BazelBackendBundle.message("console.task.sync.title"),
          message = BazelBackendBundle.message("console.task.sync.in.progress"),
          cancelAction = {
            SyncStatusService.getInstance(project).cancel()
            syncJob.cancel()
          },
          redoAction = { syncPhase(phase, buildProject) },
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
  private suspend fun doSync(
    taskId: TaskId,
    phase: SyncPhase,
    buildProject: Boolean,
  ): ProjectSyncResult {
    val syncActivityName =
      BazelBackendBundle.message(
        "console.task.sync.activity.name",
        Constants.BAZEL_DISPLAY_NAME,
      )
    val saveAndSyncHandler = serviceAsync<SaveAndSyncHandler>()
    val phaseDurations = mutableMapOf<ProjectSyncPhase, Long>()
    var syncResult = ProjectSyncResult(ProjectSyncCompletionResult.FAILURE)
    return try {
      preSync()
      UnindexedFilesScannerExecutor.getInstance(project).suspendScanningAndIndexingThenExecute(syncActivityName) {
        saveAndSyncHandler.withDisabledAutoSave {
          withBackgroundProgress(project, BazelBackendBundle.message("background.progress.syncing.project"), true) {
            reportSequentialProgress { progressReporter ->
              syncResult = executeSyncPipeline(
                progressReporter = progressReporter,
                taskId = taskId,
                phase = phase,
                buildProject = buildProject,
                phaseDurations = phaseDurations,
              )
            }
          }
        }
      }
      saveAndSyncHandler.scheduleProjectSave(project = project)
      syncResult.withPhaseDurations(phaseDurations)
    }
    catch (e: CancellationException) {
      syncResult.copy(
        completionResult = ProjectSyncCompletionResult.CANCELLED,
        failureCause = e,
      ).withPhaseDurations(phaseDurations)
    }
    catch (_: ProjectSyncAbortException) {
      syncResult.copy(completionResult = ProjectSyncCompletionResult.FAILURE).withPhaseDurations(phaseDurations)
    }
    catch (e: Exception) {
      syncResult.copy(
        completionResult = ProjectSyncCompletionResult.FAILURE,
        failureCause = e,
      ).withPhaseDurations(phaseDurations)
    }
  }

  private suspend fun executeSyncPipeline(
    progressReporter: SequentialProgressReporter,
    taskId: TaskId,
    phase: SyncPhase,
    buildProject: Boolean,
    phaseDurations: MutableMap<ProjectSyncPhase, Long>,
  ): ProjectSyncResult {
    var shouldUpdateProjectModel = false
    var syncScope: ProjectSyncScope = scope
    try {
      executePreSyncHooks(progressReporter, taskId)

      val connection = BazelServerService.getInstance(project).connection
      val bazelInfo = BazelInfoService.getInstance(project).resolveBazelInfo(taskId)
      return connection.runWithServer(taskId, bazelInfo) { server ->
        server.withOutFileHardLinksSync(projectModelUpdated = { shouldUpdateProjectModel && syncScope is ProjectSyncScope.Full }) {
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

          val storage = MutableEntityStorage.create()

          val syncWorkspace: SyncWorkspaceUpdate = phaseDurations.trackSyncPhase(ProjectSyncPhase.COLLECT_PROJECT_DETAILS) {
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
            return@withOutFileHardLinksSync ProjectSyncResult(ProjectSyncCompletionResult.FAILURE)
          }

          val workspaceSnapshot = syncWorkspace.snapshot
          val syncedTargets = workspaceSnapshot.targets.allTargetInfos().toList()
          if (phase == SyncPhase.FIRST) {
            allKnownTargets = syncedTargets.map { it.id }
            knownRepoMapping = workspaceSnapshot.repoMapping
          }

          // Brings the VFS of the project root up to date with the disk, so the importers read the current file tree.
          // The recursive refresh visits only the dirty files, which are the changes the file watcher reports and the refresh has not applied yet.
          // The file watcher can miss a local repository outside the project root, so the refresh visits all of its files.
          project.syncConsole.withSubtask(
            reporter = progressReporter,
            subtaskId = taskId.subTask("refresh-vfs"),
            text = BazelBackendBundle.message("console.task.refresh.vfs"),
          ) {
            refreshVFS(workspaceSnapshot)
          }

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
            val environment =
              ProjectSyncHookEnvironment(
                project = project,
                server = server,
                diff = storage,
                taskId = subtaskId,
                progressReporter = progressReporter,
                syncScope = syncWorkspace.scope,
                snapshot = workspaceSnapshot,
              )
            project.projectSyncHooks.forEachSubtask(subtaskId) {
              it.onSync(environment)
            }
          }

          server.outFileHardLinks.onBeforeProjectModelUpdate()
          phaseDurations.trackSyncPhase(ProjectSyncPhase.APPLY_PROJECT_MODEL) {
            updateProjectModel(
              progressReporter = progressReporter,
              storage = storage,
              taskId = taskId,
            )
            importerHelper.invokeLate(progressReporter, workspaceSnapshot, taskId)
          }

          syncScope = syncWorkspace.scope
          shouldUpdateProjectModel = true
          ProjectSyncResult(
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
      }
    }
    finally {
      executePostSyncHooks(
        progressReporter = progressReporter,
        taskId = taskId,
        projectModelUpdated = shouldUpdateProjectModel,
      )
    }
  }


  private suspend fun refreshVFS(snapshot: WorkspaceSnapshot) {
    val projectRoot = project.rootDir.toNioPath()
    val paths = snapshot.repoMapping.getLocalRepositories().localRepositories.values
      .map { projectRoot.resolve(it).normalize() }
      .filterNot { it.startsWith(projectRoot) }
      .distinct()
    // the directories of the local repositories, such as a `local_path_override`, which are outside the project root.
    val outerRepositories = withContext(Dispatchers.IO) {
      paths.mapNotNull { VirtualFileManager.getInstance().refreshAndFindFileByNioPath(it) }
    }

    VfsUtil.markDirty(/* recursive = */ true, /* reloadChildren = */ false, *outerRepositories.toTypedArray())
    RefreshQueue.getInstance().refresh(recursive = true, listOf(project.rootDir) + outerRepositories)
  }

  private suspend fun <T> BazelServerFacade.withOutFileHardLinksSync(
    projectModelUpdated: () -> Boolean,
    action: suspend () -> T,
  ): T {
    outFileHardLinks.onBeforeSync()
    try {
      return action()
    }
    finally {
      outFileHardLinks.onAfterSync(projectModelUpdated())
      BazelOutFileHardLinksState.getInstance(project).allHardLinksCreatedSuccessfully = outFileHardLinks.allHardLinksCreatedSuccessfully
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

  private suspend fun updateProjectModel(
    progressReporter: SequentialProgressReporter,
    storage: MutableEntityStorage,
    taskId: TaskId,
  ) {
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
  }

  private suspend fun executePostSyncHooks(
    progressReporter: SequentialProgressReporter,
    taskId: TaskId,
    projectModelUpdated: Boolean,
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
}
