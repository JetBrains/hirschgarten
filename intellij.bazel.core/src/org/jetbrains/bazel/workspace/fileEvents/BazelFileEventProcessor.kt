package org.jetbrains.bazel.workspace.fileEvents

import com.intellij.build.events.impl.FailureResultImpl
import com.intellij.build.events.impl.SkippedResultImpl
import com.intellij.build.events.impl.SuccessResultImpl
import com.intellij.diagnostic.rethrowControlFlowException
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.service
import com.intellij.openapi.components.serviceAsync
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.externalSystem.autolink.mapExtensionSafe
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.vfs.toNioPathOrNull
import com.intellij.platform.backend.workspace.WorkspaceModel
import com.intellij.platform.backend.workspace.storeAndGet
import com.intellij.platform.backend.workspace.virtualFile
import com.intellij.platform.workspace.jps.entities.ContentRootEntity
import com.intellij.platform.workspace.jps.entities.ModuleEntity
import com.intellij.platform.workspace.jps.entities.SourceRootEntity
import com.intellij.platform.workspace.jps.entities.modifyModuleEntity
import com.intellij.platform.workspace.storage.ImmutableEntityStorage
import com.intellij.platform.workspace.storage.MutableEntityStorage
import com.intellij.platform.workspace.storage.entities
import com.intellij.platform.workspace.storage.impl.url.toVirtualFileUrl
import com.intellij.platform.workspace.storage.url.VirtualFileUrl
import com.intellij.platform.workspace.storage.url.VirtualFileUrlManager
import com.intellij.workspaceModel.ide.isEqualOrParentOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.commons.constants.Constants
import org.jetbrains.bazel.config.BazelFeatureFlags
import org.jetbrains.bazel.config.BazelPluginBundle
import org.jetbrains.bazel.config.rootDir
import org.jetbrains.bazel.coroutines.BazelCoroutineService
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.languages.starlark.utils.StarlarkSrcsListEval
import org.jetbrains.bazel.progress.ShowConsole
import org.jetbrains.bazel.progress.syncConsole
import org.jetbrains.bazel.run.task.BazelBuildTaskListener
import org.jetbrains.bazel.server.connection
import org.jetbrains.bazel.sync.FileToTargetQuery
import org.jetbrains.bazel.sync.ProjectDirtyStateService
import org.jetbrains.bazel.sync.ProjectSyncService
import org.jetbrains.bazel.sync.environment.bazelProjectInfo
import org.jetbrains.bazel.sync.status.SyncStatusService
import org.jetbrains.bazel.sync.workspace.importer.BazelWorkspaceUpdater
import org.jetbrains.bazel.sync.workspace.importer.BazelWorkspaceUpdaterFactory
import org.jetbrains.bazel.sync.workspace.importer.WorkspaceUpdaterContext
import org.jetbrains.bazel.sync.workspace.persistence.WorkspaceSnapshotService
import org.jetbrains.bazel.target.ModuleTargetService
import org.jetbrains.bazel.target.targetStorage
import org.jetbrains.bazel.taskEvents.BazelTaskEventsService
import org.jetbrains.bazel.ui.status.BazelFileStatusRefresher
import org.jetbrains.bazel.workspace.bazelProjectDirectoriesEntity
import org.jetbrains.bazel.workspace.fileEvents.SimplifiedFileEvent.Create
import org.jetbrains.bazel.workspace.fileEvents.SimplifiedFileEvent.CreateDirectory
import org.jetbrains.bazel.workspace.fileEvents.SimplifiedFileEvent.MoveInDirectory
import org.jetbrains.bazel.workspace.indexing.IndexableContentCollector
import org.jetbrains.bazel.workspacemodel.entities.bazelModuleExtension
import org.jetbrains.bazel.workspacemodel.entities.modifyBazelProjectDirectoriesEntity
import org.jetbrains.bsp.protocol.TaskGroupId
import org.jetbrains.bsp.protocol.TaskId
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds

@ApiStatus.Internal
interface BazelFileEventProcessor {
  /**
   * Return true if events were queued and processed
   */
  suspend fun enqueue(events: List<VFileEvent>): Deferred<BazelFileEventProcessorResult>

  /**
   * Check if queue is empty and no events are being processed
   */
  fun isIdle(): Boolean

  companion object {
    @JvmStatic
    fun getInstance(project: Project): BazelFileEventProcessor = project.service()
  }
}

/**
 * Processing result. To be used in tests
 */
@ApiStatus.Internal
class BazelFileEventProcessorResult(
  val removedFromModel: Collection<Path>,
  val addedToModel: Collection<Path>,
  val failedToEvaluate: Collection<Path>,
) {
  fun isEmpty(): Boolean =
    removedFromModel.isEmpty() && addedToModel.isEmpty() && failedToEvaluate.isEmpty()

  companion object {
    val EMPTY: BazelFileEventProcessorResult =
      BazelFileEventProcessorResult(emptyList(), emptyList(), emptyList())
  }
}

@ApiStatus.Internal
open class DefaultBazelFileEventProcessor(private val project: Project) : BazelFileEventProcessor {
  private val targetUtils = project.targetStorage
  private val eventsQueue = Channel<EventsBatch>(Channel.UNLIMITED)

  private val eventsRequestCounter = AtomicInteger(0)
  private val eventsProcessCounter = AtomicInteger(0)

  private class EventsBatch(
    val events: List<SimplifiedFileEvent>,
    val result: CompletableDeferred<BazelFileEventProcessorResult>,
  )

  init {
    //coroutineScope.launch {
    BazelCoroutineService.getInstance(project).start {
      while(true) {
        val batches = ArrayList<EventsBatch>()
        batches.add(eventsQueue.receive())
        // load all available events after small pause
        do {
          delay(PROCESSING_DELAY)
          val moreEvents = eventsQueue.tryReceive().getOrNull()
          if (moreEvents != null) {
            batches.add(moreEvents)
          }
        } while (moreEvents != null)
        processEventsBatch(batches)
      }
    }
  }

  override suspend fun enqueue(events: List<VFileEvent>): Deferred<BazelFileEventProcessorResult> {
    // if a project has no targets, there is no point in processing (also, it could interrupt the initial sync)
    targetUtils.awaitLoaded()
    if (targetUtils.getTotalTargetCount() == 0)
      return CompletableDeferred(BazelFileEventProcessorResult.EMPTY)

    // No directory is known. Startup or tests?
    val projectRootPath = project.bazelProjectInfo.projectRootDir?.toNioPathOrNull()
    if (projectRootPath == null)
      return CompletableDeferred(BazelFileEventProcessorResult.EMPTY)

    val fileIndex = ProjectRootManager.getInstance(project).fileIndex
    val fileManager = VirtualFileManager.getInstance()
    val simplifiedEvents = events
      .mapNotNull { SimplifiedFileEvent.from(it) }
      .filter { it.shouldBeProcessed(project, projectRootPath) }
      .filter {
        readAction { !it.affectsExcludedFiles(fileIndex, fileManager) }
      }

    if (simplifiedEvents.isEmpty())
      return CompletableDeferred(BazelFileEventProcessorResult.EMPTY)

    val result = CompletableDeferred<BazelFileEventProcessorResult>()
    eventsRequestCounter.addAndGet(simplifiedEvents.size)
    eventsQueue.send(EventsBatch(simplifiedEvents, result))
    return result
  }

  override fun isIdle(): Boolean {
    return eventsRequestCounter.get() == eventsProcessCounter.get()
  }

  private val allowBazelQuery: Boolean get() = BazelFeatureFlags.queryBazelOnFileEvents

  private suspend fun processEventsBatch(batches: List<EventsBatch>) {
    val jobManager = FileEventJobManager.getInstance(project)
    val lastSyncTaskGroupId = project.serviceAsync<ProjectSyncService>().lastSyncTaskId?.taskGroupId
    val taskGroupId = lastSyncTaskGroupId ?: TaskGroupId("file-event-" + Random.nextBytes(8).toHexString())
    val taskId = taskGroupId.task("file-event-processing")

    val events = batches.flatMap { it.events }
    val result = AtomicReference(BazelFileEventProcessorResult.EMPTY)

    val processingJob = jobManager.runFileEventsProcessing {
      BazelCoroutineService.getInstance(project).startAsync(true) {
        try {
          val workspaceModel = project.serviceAsync<WorkspaceModel>()
          val entityStorageDiff = MutableEntityStorage.from(workspaceModel.currentSnapshot)

          BazelFileEventProgressReporter.runWithProgressBar(project) { bazelReporter ->
            val context = ProcessingContext(
              urlManager = workspaceModel.getVirtualFileUrlManager(),
              workspaceModel = workspaceModel,
              workspaceSnapshot = workspaceModel.currentSnapshot,
              entityStorageDiff = entityStorageDiff,
              taskId = taskId,
              progressReporter = bazelReporter,
            )

            val processed = processEventsBatchImpl(
              events = events,
              context = context,
            )
            result.set(processed)
          }
        }
        catch (ex: Throwable) {
          if (ex !is CancellationException)
            logger.error(ex)
          throw ex
        }
      }
    }

    try {
      if (processingJob == null) {
        // Cannot spawn job, most likely sync is in progress
        return
      }

      // no need to start sync console task if no Bazel processing is allowed
      if (allowBazelQuery) {
        startSyncConsoleTask(project, processingJob, taskId)
      }
      try {
        processingJob.join()
      }
      finally {
        BazelTaskEventsService.getInstance(project).removeListener(taskId.taskGroupId)
      }
    }
    finally {
      eventsProcessCounter.addAndGet(events.size)
      batches.forEach {
        logger.runCatching { it.result.complete(result.get()) }
      }
      BazelFileStatusRefresher.getInstance(project).refreshAllFilesPresentation()
    }
  }

  private fun startSyncConsoleTask(project: Project, processingJob: Job, taskId: TaskId) {
    val syncConsole = project.syncConsole
    syncConsole.startTask(
      taskId = taskId,
      title = BazelPluginBundle.message("file.change.processing.title"),
      message = BazelPluginBundle.message("file.change.processing.message.start"),
      showConsole = ShowConsole.ON_FAIL,
      cancelAction = { processingJob.cancel() },
    )
    val taskListener = BazelBuildTaskListener(syncConsole)
    BazelTaskEventsService.getInstance(project).saveListener(taskId.taskGroupId, taskListener)
    processingJob.invokeOnCompletion { exception ->
      val (message, result) =
        when (exception) {
          null -> BazelPluginBundle.message("file.change.processing.message.finish") to SuccessResultImpl()
          is CancellationException -> BazelPluginBundle.message("file.change.processing.message.cancelled") to SkippedResultImpl()
          else -> BazelPluginBundle.message("file.change.processing.message.failed") to FailureResultImpl(exception)
        }
      project.syncConsole.finishTask(taskId, message, result)
    }
  }

  private suspend fun processEventsBatchImpl(
    events: List<SimplifiedFileEvent>,
    context: ProcessingContext,
  ): BazelFileEventProcessorResult {
    val planarizedEvents = events.flatMap { event ->
      if (event is CreateDirectory) {
        collectFilesUnder(event.newVirtualFile) { file -> Create(file.path, file) }
      } else if (event.newVirtualFile?.isDirectory == true) {
        collectMovedFiles(event)
      } else {
        listOf(event)
      }
    }

    val updaterContext = WorkspaceUpdaterContext(
      project = project,
      vfuManager = context.urlManager,
      workspaceModel = context.workspaceModel,
      currentSnapshot = context.workspaceSnapshot,
      entityStorageDiff = context.entityStorageDiff,
    )
    val updaters = BazelWorkspaceUpdaterFactory.EP_NAME.mapExtensionSafe { it.createWorkspaceUpdater(updaterContext) }

    val sourceProcessingResult = doProcessSourceFileEvents(planarizedEvents.filter { it.affectsSourceFile(project) }, context, updaters)
    val sourceModelChanged = sourceProcessingResult.removedFromModel.isNotEmpty() || sourceProcessingResult.addedToModel.isNotEmpty()

    doProcessBazelFileEvents(planarizedEvents.filter { it.affectsBazelConfigFile() })

    val indexedFilesModelChanged = updateIndexedFilesInModel(planarizedEvents, context)

    // Finalize and apply changes
    if (sourceModelChanged || indexedFilesModelChanged) {
      context.progressReporter.finalisingStep {
        context.workspaceModel.update("File event processing (Bazel)") {
          it.applyChangesFrom(context.entityStorageDiff)
        }
      }
    }

    for (updater in updaters) {
      try {
        updater.commit()
      }
      catch (e: Throwable) {
        rethrowControlFlowException(e)
        logger.error(e)
      }
    }

    return sourceProcessingResult
  }

  /**
   * Turns a move or a rename of a directory into a [MoveInDirectory] for each file in it.
   * The directory is at its new path after the event, so the walk finds its files there.
   * Any other directory event gives nothing.
   * A deleted directory has no files to walk, and the project listener gets an event for each of its files.
   */
  private fun collectMovedFiles(event: SimplifiedFileEvent): List<SimplifiedFileEvent> {
    val oldDirectory = event.fileRemoved ?: return emptyList()
    if (event.fileAdded == null) return emptyList()
    val directory = event.newVirtualFile ?: return emptyList()

    return collectFilesUnder(directory) { file ->
      VfsUtilCore.getRelativePath(file, directory)?.let { MoveInDirectory(oldDirectory.resolve(it), file) }
    }
  }

  private fun collectFilesUnder(root: VirtualFile?, toEvent: (VirtualFile) -> SimplifiedFileEvent?): List<SimplifiedFileEvent> {
    if (root == null || !root.isValid) return emptyList()
    val projectRootPath = project.rootDir.toNioPath() // enqueue method ensures it exists

    val filesInDirectory = ArrayList<SimplifiedFileEvent>()
    try {
      ProjectFileIndex.getInstance(project).iterateContentUnderDirectory(root) { file ->
        if (!file.isValid) return@iterateContentUnderDirectory true
        if (!file.isDirectory) {
          val fileEvent = toEvent(file)
          if (fileEvent != null && fileEvent.shouldBeProcessed(project, projectRootPath))
            filesInDirectory.add(fileEvent)
        }
        true
      }
    }
    catch (ex: IllegalArgumentException) {
      logger.debug("Stopped collecting files for stale directory ${root.path}", ex)
    }
    return filesInDirectory
  }

  private fun updateIndexedFilesInModel(
    events: List<SimplifiedFileEvent>,
    context: ProcessingContext,
  ): Boolean {
    val directoriesEntity = context.entityStorageDiff.bazelProjectDirectoriesEntity() ?: return false
    val indexableRecursiveRoots = directoriesEntity.indexableRecursiveRoots.mapNotNullTo(hashSetOf(), VirtualFileUrl::virtualFile)
    val indexableContentCollector by lazy {
      IndexableContentCollector(
        project = project,
        indexPatterns = directoriesEntity.indexPatterns,
        includedRoots = directoriesEntity.includedRoots.mapNotNullTo(mutableSetOf(), VirtualFileUrl::virtualFile),
        excludedRoots = directoriesEntity.excludedRoots.mapNotNullTo(mutableSetOf(), VirtualFileUrl::virtualFile),
        contentRoots = context.entityStorageDiff
          .entities<ContentRootEntity>()
          .mapNotNullTo(hashSetOf()) { it.url.virtualFile },
      )
    }
    val removedUrls = events.mapNotNullTo(hashSetOf()) { it.fileRemoved?.toVirtualFileUrl(context.urlManager) }
    val newUrls = events.mapNotNullTo(hashSetOf()) {
      val newVirtualFile = it.newVirtualFile ?: return@mapNotNullTo null
      // already indexed under recursive roots
      if (VfsUtilCore.isUnder(newVirtualFile, indexableRecursiveRoots)) return@mapNotNullTo null
      // not specified for indexing
      if (!indexableContentCollector.shouldBeIndexed(newVirtualFile)) return@mapNotNullTo null
      context.urlManager.storeAndGet(newVirtualFile)
    }
    if (removedUrls.isEmpty() && newUrls.isEmpty()) return false
    val updatedIndexableNonRecursiveRoots = directoriesEntity
      .indexableNonRecursiveRoots
      .filterNotTo(hashSetOf()) { it in removedUrls }
      .plus(newUrls)
    if (updatedIndexableNonRecursiveRoots == directoriesEntity.indexableNonRecursiveRoots.toSet()) return false
    context.entityStorageDiff.modifyBazelProjectDirectoriesEntity(directoriesEntity) {
      indexableNonRecursiveRoots = updatedIndexableNonRecursiveRoots.toMutableList()
    }
    return true
  }

  private suspend fun doProcessSourceFileEvents(
    events: List<SimplifiedFileEvent>,
    context: ProcessingContext,
    updaters: List<BazelWorkspaceUpdater>,
  ): BazelFileEventProcessorResult {
    if (events.isEmpty()) return BazelFileEventProcessorResult.EMPTY
    val failedEvalPaths = ArrayDeque<Path>()
    val targetsByPath: Map<Path, List<Label>> =
      context.progressReporter.queryStep {
        events
          .mapNotNull { event -> event.toPathAndVFile()?.takeIf { !it.vFile.isDirectory } }
          .distinctBy { it.path }
          .let { files ->
            // avoid running a Bazel query when not required (BAZEL-2458)
            if (files.isNotEmpty()) {
              invertedSourcesQuery(context.taskId, files, failedEvalPaths, context)
            }
            else {
              emptyMap()
            }
          }
      }

    val visitedRemovedPaths = HashSet<Path>()
    val visitedAddedPaths = HashSet<Path>()

    val removedFromWSM = HashSet<Path>()
    val addedToWSM = HashSet<Path>()

    context.progressReporter.updateModelStep {
      for (event in events) {
        val removedFile = event.fileRemoved
        val addedFile = event.fileAdded

        context.progressReporter.message(addedFile?.toString() ?: removedFile?.toString() ?: "")

        val removedFileUrl = removedFile?.let { context.urlManager.fromPath(it.toString()) }
        val addedFileUrl = addedFile?.let { context.urlManager.fromPath(it.toString()) }

        val oldTargets: Set<Label> = removedFile?.let { targetUtils.getTargetsForPath(it) }?.toSet() ?: emptySet()
        val newTargets: Set<Label> = addedFile?.let { targetsByPath[it] }?.toSet() ?: emptySet()

        if (removedFile != null && oldTargets.isNotEmpty() && visitedRemovedPaths.add(removedFile)) {
          targetUtils.removeFileToTargetIdEntry(removedFile)
          oldTargets.forEach { toRemove ->
            val newPath = addedFile?.takeIf { toRemove !in newTargets }
            if (updaters.any { it.handles { removeFileFromTarget(toRemove, removedFile, newPath) } }) {
              removedFromWSM.add(removedFile)
              return@forEach
            }

            for (module in toRemove.toModuleEntities(context.workspaceSnapshot, project)) {
              val contentRoots = module.contentRoots.filter {
                it.url == removedFileUrl ||
                !newTargets.contains(toRemove) && it.url == addedFileUrl
              }
              if (contentRoots.isNotEmpty()) {
                contentRoots.forEach { context.entityStorageDiff.removeEntity(it) }
                removedFromWSM.add(removedFile)
              }
            }
          }
        }

        if (addedFile != null && newTargets.isNotEmpty() && visitedAddedPaths.add(addedFile) && addedFileUrl != null) {
          targetUtils.addFileToTargetIdEntry(addedFile, newTargets)
          newTargets.forEach { toAdd ->
            if (updaters.any { it.handles { addFileToTarget(toAdd, addedFile) } }) {
              addedToWSM.add(addedFile)
              return@forEach
            }

            for (module in toAdd.toModuleEntities(context.workspaceSnapshot, project)) {
              if (addFileToModule(addedFileUrl, context.entityStorageDiff, module)) {
                addedToWSM.add(addedFile)
              }
            }
          }
        }
      }
    }

    return BazelFileEventProcessorResult(
      removedFromModel = removedFromWSM,
      addedToModel = addedToWSM,
      failedToEvaluate = failedEvalPaths,
    )
  }

  /**
   * Marks the package of every changed Bazel configuration file dirty, so that the IDE offers a sync.
   */
  private fun doProcessBazelFileEvents(events: List<SimplifiedFileEvent>) {
    if (events.isEmpty()) return

    val paths = events.flatMap { it.affectedPaths() }.distinct()
    if (paths.any { it.fileName.toString() !in Constants.BUILD_FILE_NAMES }) {
      ProjectDirtyStateService.getInstance(project).markWholeProjectDirty("Config file change")
      return
    }

    ProjectDirtyStateService.getInstance(project).markDirty(paths.map { it.parent })
  }

  protected open suspend fun invertedSourcesQuery(
    taskId: TaskId,
    files: Collection<PathAndVFile>,
    failedEvalPaths: MutableList<Path>,
    context: ProcessingContext,
  ): Map<Path, List<Label>> {
    // Heuristically evaluate targets by looking into PSI
    val missingEvaluation = ArrayList<PathAndVFile>()
    val eval = StarlarkSrcsListEval(project)

    val evaluated: Map<Path, List<Label>> = files.mapNotNull { file ->
      context.progressReporter.message(file.path.toString())
      val targets = readAction { eval.findTargetsForSourceFile(file.vFile) }
      if (targets.isEmpty()) {
        // Cannot determine the targets for file - show "Resync" button.
        missingEvaluation.add(file)
        return@mapNotNull null
      }
      val srcTargets = targets.filter { it.value.contains(StarlarkSrcsListEval.Kind.Srcs) }.map { it.key }
      if (srcTargets.isEmpty()) {
        // file is in resources only. Everything OK, skip it
        return@mapNotNull null
      }

      file.path to srcTargets
    }.toMap()

    val queried: Map<Path, List<Label>> = if (missingEvaluation.isNotEmpty() && allowBazelQuery) {
      logger.warn("Cannot evaluate targets for ${missingEvaluation.size} new files. Querying Bazel: ${missingEvaluation.take(3).joinToString()}")
      context.progressReporter.message(BazelPluginBundle.message("file.change.processing.step.query"))
      queryTargetsForFile(project, missingEvaluation.map { it.path }, taskId) ?: emptyMap()
    } else {
      emptyMap()
    }

    val missingFiles: List<PathAndVFile> = missingEvaluation.filterNot { queried.containsKey(it.path) }
    if (missingFiles.isNotEmpty()) {
      logger.warn(
        "Cannot evaluate targets for ${missingFiles.size} new files. Show \"Sync Bazel changes\" button. " +
        missingFiles.take(3).joinToString { it.path.toString() },
      )
      failedEvalPaths.addAll(missingFiles.map { it.path })

      // Marks the BUILD file that owns each file of [missingFiles] as dirty.
      val dirtyState = ProjectDirtyStateService.getInstance(project)
      for (file in missingFiles) {
        val buildFile = eval.findBuildFileForSourceFile(file.vFile)
        if (buildFile != null) {
          dirtyState.markDirty(listOf(buildFile.parent.toNioPath()))
        }
      }
    }

    return evaluated + queried
  }

  protected data class PathAndVFile(val path: Path, val vFile: VirtualFile)

  private fun SimplifiedFileEvent.toPathAndVFile(): PathAndVFile? {
    return if (fileAdded != null && newVirtualFile != null)
      PathAndVFile(fileAdded, newVirtualFile)
    else
      null
  }

  // return true if was added, false if already present in content roots
  private fun addFileToModule(
    url: VirtualFileUrl,
    entityStorageDiff: MutableEntityStorage,
    module: ModuleEntity,
  ): Boolean {
    // we don't want to duplicate source content roots
    if (module.contentRoots.any { contentRoot ->
        contentRoot.sourceRoots.any { sourceRoot ->
          sourceRoot.url.isEqualOrParentOf(url)
        }
      })
      return false

    val sourceRootTypeId = module.bazelModuleExtension?.rootTypeId?.default
                           ?: return false

    entityStorageDiff.modifyModuleEntity(module) {
      if (contentRoots.any { contentRoot ->
          contentRoot.sourceRoots.any { sourceRoot ->
            sourceRoot.url.isEqualOrParentOf(url)
          }
        })
        return@modifyModuleEntity

      contentRoots += ContentRootEntity(
        url = url,
        excludedPatterns = emptyList(),
        entitySource = module.entitySource,
      ) {
        sourceRoots += listOf(
          SourceRootEntity(
            url = url,
            entitySource = module.entitySource,
            rootTypeId = sourceRootTypeId,
          ),
        )
      }
    }
    return true
  }

  protected data class ProcessingContext(
    val urlManager: VirtualFileUrlManager,
    val workspaceModel: WorkspaceModel,
    val workspaceSnapshot: ImmutableEntityStorage,
    val entityStorageDiff: MutableEntityStorage,
    val taskId: TaskId,
    val progressReporter: BazelFileEventProgressReporter,
  )
}

/** Returns `false` when [action] fails, so the default processing handles the file. */
private suspend fun BazelWorkspaceUpdater.handles(action: suspend BazelWorkspaceUpdater.() -> Boolean): Boolean {
  return try {
    action()
  }
  catch (e: Throwable) {
    rethrowControlFlowException(e)
    logger.error(e)
    false
  }
}

private fun Label.toModuleEntities(storage: ImmutableEntityStorage, project: Project): List<ModuleEntity> =
  project.service<ModuleTargetService>().findModulesByLabel(storage, this)

private suspend fun queryTargetsForFile(project: Project, filePaths: List<Path>, taskId: TaskId): Map<Path, List<Label>>? {
  if (project.serviceAsync<SyncStatusService>().isSyncInProgress)
    return null

  return try {
    val repoMapping = project.serviceAsync<WorkspaceSnapshotService>().currentSnapshot().repoMapping
    project.connection.runWithServer(taskId) { server ->
      FileToTargetQuery.findDependantTargetsFromPaths(
        server = server,
        paths = filePaths,
        repoMapping = repoMapping,
        taskId = taskId,
      )
    }.filterValues { targets -> targets.isNotEmpty() }
  }
  catch (ex: Exception) {
    rethrowControlFlowException(ex)
    logger.debug(ex)
    null
  }
}

private val PROCESSING_DELAY = 250.milliseconds // not noticeable by the user, but if there are many events simultaneously, we will get them all

private val logger = Logger.getInstance(BazelFileEventProcessor::class.java)
