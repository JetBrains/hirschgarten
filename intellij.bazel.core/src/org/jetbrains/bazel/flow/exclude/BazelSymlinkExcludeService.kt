package org.jetbrains.bazel.flow.exclude

import com.intellij.openapi.application.backgroundWriteAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.platform.backend.workspace.WorkspaceModel
import com.intellij.platform.diagnostic.telemetry.helpers.useWithScope
import com.intellij.platform.workspace.storage.impl.url.toVirtualFileUrl
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import com.intellij.util.concurrency.annotations.RequiresReadLockAbsence
import com.intellij.util.concurrency.annotations.RequiresWriteLock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.annotations.VisibleForTesting
import org.jetbrains.bazel.commons.symlinks.BazelConvenienceSymlinksScanner
import org.jetbrains.bazel.performance.bspTracer
import org.jetbrains.bazel.workspace.bazelProjectDirectoriesEntity
import org.jetbrains.bazel.workspace.excludeSymlinksFromFileWatcher
import org.jetbrains.bazel.workspacemodel.entities.BazelSymlinkExcludeEntity
import org.jetbrains.bazel.workspacemodel.entities.BazelSymlinkExcludeEntitySource
import org.jetbrains.bazel.workspacemodel.entities.modifyBazelProjectDirectoriesEntity
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds

@ApiStatus.Internal
@Service(Service.Level.PROJECT)
class BazelSymlinkExcludeService(
  private val project: Project,
  private val coroutineScope: CoroutineScope
) : DumbAware {
  private val symlinkUpdatesFlow: MutableSharedFlow<Unit> = MutableSharedFlow(replay = 1)

  @Volatile
  private var symlinksToExclude: Set<Path> = emptySet()

  init {
    // batch bulk symlink updates
    coroutineScope.launch(Dispatchers.Default) {
      @OptIn(FlowPreview::class)
      symlinkUpdatesFlow.debounce(1.seconds)
        .collect { refreshWorkspaceModel() }
    }
  }

  fun getBazelSymlinksToExclude(): Set<Path> = symlinksToExclude

  suspend fun scanForBazelSymlinksToExclude(bazelWorkspace: Path): Set<Path> {
    val computedSymlinks = measure("BazelSymlinkExcludeService.scanForBazelSymlinksToExclude.ms") {
      coroutineScope.async(Dispatchers.IO) {
        logger.info("Scanning directory for bazel symlinks to exclude: $bazelWorkspace")
        BazelConvenienceSymlinksScanner(bazelWorkspace).scan()
      }.await()
    }

    if (computedSymlinks.isNotEmpty()) {
      logger.info("Found bazel symlinks to exclude during workspace scan: $computedSymlinks")
      backgroundWriteAction {
        addBazelSymlinksToExclude(computedSymlinks)
      }
    }
    else if (hasSymlinkExcludeEntities()) {
      backgroundWriteAction {
        syncSymlinkExcludeEntities()
      }
    }

    return computedSymlinks
  }

  @RequiresWriteLock
  fun addBazelSymlinksToExclude(newSymlinks: Set<Path>) {
    ThreadingAssertions.assertWriteAccess()
    logger.info("Excluding newly detected Bazel symlinks: $newSymlinks")
    excludeSymlinksFromFileWatcher(newSymlinks.toList())
    symlinksToExclude = symlinksToExclude + newSymlinks
    syncSymlinkExcludeEntities()
    symlinkUpdatesFlow.tryEmit(Unit)
  }

  /** Makes the [BazelSymlinkExcludeEntity] set equal to [symlinksToExclude]. */
  @RequiresWriteLock
  private fun syncSymlinkExcludeEntities() {
    val workspaceModel = WorkspaceModel.getInstance(project)
    val urlManager = workspaceModel.getVirtualFileUrlManager()
    val urls = symlinksToExclude.mapTo(HashSet()) { it.toVirtualFileUrl(urlManager) }
    val entities = workspaceModel.currentSnapshot.entities(BazelSymlinkExcludeEntity::class.java).toList()
    val staleEntities = entities.filter { it.symlink !in urls }
    val newUrls = urls - entities.mapTo(HashSet()) { it.symlink }
    if (staleEntities.isEmpty() && newUrls.isEmpty()) return
    workspaceModel.updateProjectModel("Update the excluded Bazel symlinks") { storage ->
      staleEntities.forEach { storage.removeEntity(it) }
      newUrls.forEach { storage.addEntity(BazelSymlinkExcludeEntity(it, BazelSymlinkExcludeEntitySource)) }
    }
  }

  private fun hasSymlinkExcludeEntities(): Boolean =
    WorkspaceModel.getInstance(project).currentSnapshot.entities(BazelSymlinkExcludeEntity::class.java).any()

  @VisibleForTesting
  @RequiresBackgroundThread(generateAssertion = false /* IJPL-115548 */)
  @RequiresReadLockAbsence
  suspend fun refreshWorkspaceModel() {
    logger.info("Refreshing workspace model with excluded symlinks")
    val workspaceModel = WorkspaceModel.getInstance(project)
    val newSymlinksUrls = symlinksToExclude.map { it.toVirtualFileUrl(workspaceModel.getVirtualFileUrlManager()) }
    workspaceModel.update("Add new excluded symlinks") { mutableEntityStorage ->
      val bazelProjectDirectoriesEntity = mutableEntityStorage.bazelProjectDirectoriesEntity() ?: return@update
      mutableEntityStorage.modifyBazelProjectDirectoriesEntity(bazelProjectDirectoriesEntity) {
        this.excludedRoots = this.excludedRoots.plus(newSymlinksUrls).distinct().toMutableList()
      }
    }
  }

  private suspend inline fun <T> measure(spanName: String, crossinline f: suspend () -> T): T =
    bspTracer.spanBuilder(spanName).useWithScope { f() }

  companion object {
    @JvmStatic
    fun getInstance(project: Project): BazelSymlinkExcludeService = project.service()

    private val logger = logger<BazelSymlinkExcludeService>()
  }
}
