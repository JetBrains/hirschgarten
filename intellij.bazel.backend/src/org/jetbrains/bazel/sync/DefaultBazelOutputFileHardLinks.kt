package org.jetbrains.bazel.sync.workspace.mapper.normal

import com.intellij.diagnostic.rethrowControlFlowException
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.getProjectDataPath
import com.intellij.openapi.util.io.NioFiles
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.RefreshQueue
import com.intellij.util.io.createParentDirectories
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.annotations.VisibleForTesting
import org.jetbrains.bazel.commons.BazelInfo
import org.jetbrains.bazel.config.rootDir
import org.jetbrains.bazel.coroutines.BazelCoroutineService
import org.jetbrains.bazel.sync.BazelOutFileHardLinks
import org.jetbrains.bazel.utils.readSymbolicLinkTarget
import org.jetbrains.bazel.utils.rebase
import org.jetbrains.bazel.utils.rebaseOrNull
import org.jetbrains.bazel.utils.toRealPathOrNull
import java.io.IOException
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.PathWalkOption
import kotlin.io.path.createLinkPointingTo
import kotlin.io.path.createSymbolicLinkPointingTo
import kotlin.io.path.deleteRecursively
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readAttributes
import kotlin.io.path.walk

@ApiStatus.Internal
const val HARDLINKS_DIR_NAME: String = "intellij-hardlinks"

@Service(Service.Level.PROJECT)
internal class BazelOutputFileHardLinksService(private val project: Project) {
  private var hardLinks: DefaultBazelOutputFileHardLinks? = null

  @Synchronized
  fun getHardLinks(bazelInfo: BazelInfo): DefaultBazelOutputFileHardLinks =
    hardLinks?.takeIf { it.bazelOutputBase == bazelInfo.outputBase }
    ?: DefaultBazelOutputFileHardLinks(project, bazelInfo).also { hardLinks = it }

  companion object {
    fun getInstance(project: Project): BazelOutputFileHardLinksService = project.service()
  }
}

@ApiStatus.Internal
class DefaultBazelOutputFileHardLinks(
  private val project: Project,
  bazelInfo: BazelInfo,
): BazelOutFileHardLinks {
  internal val bazelOutputBase: Path = bazelInfo.outputBase
  private val bazelExternalDir: Path = bazelOutputBase.resolve("external")

  /**
   * We can only create hard links in the same filesystem and same partition as Bazel's output base (BAZEL-3113).
   * To guarantee this, we create hard links in Bazel's output base itself, see [Bazel docs](https://bazel.build/remote/output-directories#layout-diagram).
   * A side effect of this is that upon `bazel clean --expunge` in a workspace, the respective hard links will be deleted,
   * thereby preventing overly high disk usage. However, in that case the IDE will get red code.
   * Regular `bazel clean` or `--remote_download_minimal` won't have an effect as they only affect execroot, not the whole output base.
   */
  @VisibleForTesting
  val cacheDir: Path = bazelOutputBase.resolve(HARDLINKS_DIR_NAME)
  private val hardLinksDuringSync = ConcurrentHashMap<Path, Deferred<HardLink>>()
  private val missingFilesDuringSync = ConcurrentHashMap.newKeySet<Path>()
  private val syncRunning = AtomicBoolean(false)
  private val failedHardLinkFiles = ConcurrentHashMap.newKeySet<Path>()

  override val outputFilesWithoutHardLink: Collection<Path>
    get() = failedHardLinkFiles.toList()

  /**
   * @param path the hard link, or the original file when [failed] is true
   */
  private class HardLink(val path: Path, val failed: Boolean = false)

  override suspend fun createOutputFileHardLinks(files: Collection<Path>): List<Path> {
    if (files.isEmpty()) return emptyList()
    if (!syncRunning.get()) return files.toList()

    var retainedPaths: MutableList<Path>? = null
    var hardLinkedPaths: MutableList<Deferred<HardLink>>? = null

    val realPaths: Map<Path, Deferred<Path?>> = coroutineScope {
      files.associateWith { originalFile ->
        async(limitedDispatcher) {
          if (hardLinksDuringSync.containsKey(originalFile)) return@async null  // avoid duplicate computation
          val attributes = runCatching { originalFile.readAttributes<BasicFileAttributes>(LinkOption.NOFOLLOW_LINKS) }.getOrNull()
          if (attributes == null) {  // file doesn't exist
            null
          }
          else if (!attributes.isSymbolicLink) {
            originalFile
          }
          else {
            // We can be missing directory symlinks here by only resolving the last path segment. But this is much quicker than toRealPath on macOS.
            // This is OK for C++ virtual headers that only symlink files (see, e.g., VirtualIncludesTest), but can be problematic in the future.
            originalFile.readSymbolicLinkTarget()?.let(::resolveExternalRepositoryRoot)
          }
        }
      }
    }

    val rootDirPath = project.rootDir.toNioPath()
    for (originalFile in files) {
      hardLinksDuringSync[originalFile]?.let { existing ->
        (hardLinkedPaths ?: mutableListOf<Deferred<HardLink>>().also { hardLinkedPaths = it }).add(existing)
        continue
      }
      val realFile = realPaths[originalFile]?.await()
      if (realFile == null) {
        missingFilesDuringSync.add(originalFile)
        continue
      }

      // Hardlink only Bazel output files
      if (!originalFile.startsWith(bazelOutputBase)) {
        (retainedPaths ?: mutableListOf<Path>().also { retainedPaths = it }).add(originalFile)
        continue
      }

      /**
       * Don't recreate the hard link unnecessarily to avoid spamming the file watcher (and because creating a link is expensive).
       * Also, the hard link may exist on disk, but if we delete the original file
       * and recreate it, then the link will point to the old version!
       */
      // Use await() on a Deferred instead of a blocking computeIfAbsent to avoid thread starvation (BAZEL-3095)
      val hardLink = hardLinksDuringSync.computeIfAbsent(originalFile) { originalFile ->
        BazelCoroutineService.getInstance(project).startAsync {
          withContext(limitedDispatcher) {
            val targetHardLink = originalFile.rebase(from = bazelOutputBase, to = cacheDir)
            try {
              val targetHardLinkAttributes =
                runCatching { targetHardLink.readAttributes<BasicFileAttributes>(LinkOption.NOFOLLOW_LINKS) }.getOrNull()
              createHardLinkOrSymbolicLink(targetHardLink, targetHardLinkAttributes, rootDirPath, realFile, originalFile)
              HardLink(targetHardLink)
            }
            catch (e: Throwable) {
              rethrowControlFlowException(e)
              logger.warn("Failed to create hard link for $realFile", e)
              failedHardLinkFiles.add(realFile)
              HardLink(realFile, failed = true)
            }
          }
        }
      }
      (hardLinkedPaths ?: mutableListOf<Deferred<HardLink>>().also { hardLinkedPaths = it }).add(hardLink)
    }

    if (hardLinkedPaths == null)
      return retainedPaths ?: emptyList()

    return (retainedPaths ?: emptyList()) + hardLinkedPaths.awaitAll().map { it.path }
  }

  @OptIn(ExperimentalPathApi::class)
  private suspend fun createHardLinkOrSymbolicLink(
    targetHardLink: Path,
    targetHardLinkAttributes: BasicFileAttributes?,
    rootDirPath: Path,
    realFile: Path,
    originalFile: Path,
  ) {
    if (shouldCreateSymLink(realFile, rootDirPath)) {
      if (targetHardLinkAttributes?.isSymbolicLink == true && targetHardLink.toRealPathOrNull() == realFile) {
        return  // The symlink stayed the same
      }
      try {
        targetHardLink.deleteRecursively()
        targetHardLink.createParentDirectories()
        targetHardLink.createSymbolicLinkPointingTo(realFile)
        return
      }
      catch (e: IOException) {
        logger.warn("Failed to create symlink, Windows without Developer Mode?", e)
        // fallthrough to hardlinking
      }
    }
    if (originalFile.isDirectory()) {
      if (targetHardLinkAttributes != null && !targetHardLinkAttributes.isDirectory) targetHardLink.deleteRecursively()
      createOutputFileHardLinks(originalFile.walk(PathWalkOption.FOLLOW_LINKS).toList())
    }
    else {
      // Hard link. Bazel always deletes and recreates a file when modifying it,
      // meaning the hard link is gonna point to a deleted file with an older timestamp in that case.
      if (targetHardLinkAttributes != null && !targetHardLinkAttributes.isSymbolicLink && !targetHardLinkAttributes.isDirectory
          && targetHardLinkAttributes.lastModifiedTime() == realFile.getLastModifiedTime()) {
        return  // The hard link is up to date
      }
      targetHardLink.deleteRecursively()
      targetHardLink.createParentDirectories()
      targetHardLink.createLinkPointingTo(realFile)
    }
  }

  /**
   * The [target] with the root of its external repository resolved, when that root is a symlink.
   * Bazel links the root of a local repository into the workspace, see [shouldCreateSymLink].
   * This reads only the one symlink of the root. [Path.toRealPath] resolves each parent directory, and that is slow on macOS (BAZEL-3580).
   */
  private fun resolveExternalRepositoryRoot(target: Path): Path {
    if (!target.startsWith(bazelExternalDir) || target.nameCount <= bazelExternalDir.nameCount) return target
    val repositoryRoot = bazelExternalDir.resolve(target.getName(bazelExternalDir.nameCount))
    val repositoryRootTarget = repositoryRoot.readSymbolicLinkTarget() ?: return target
    return target.rebase(from = repositoryRoot, to = repositoryRootTarget)
  }

  private fun shouldCreateSymLink(realFile: Path, rootDirPath: Path): Boolean {
    // If realFile is a source file, that means the originalFile was a symlink into the source tree.
    // In that case we should try to create a symlink instead, so that we know where to find the original file (used by CLion: CPP-52156)
    return realFile.startsWith(rootDirPath)
  }

  override fun onBeforeSync() {
    hardLinksDuringSync.clear()
    missingFilesDuringSync.clear()
    syncRunning.set(true)
    failedHardLinkFiles.clear()
  }

  override suspend fun onBeforeProjectModelUpdate() {
    if (!syncRunning.get()) return
    hardLinksDuringSync.values.awaitAll()
    refreshCacheDir()
  }

  override suspend fun onAfterSync(fullProjectModelUpdated: Boolean) {
    if (syncRunning.compareAndSet(true, false)) {
      try {
        val hardLinks = hardLinksDuringSync.values.awaitAll()
        if (fullProjectModelUpdated) {
          // If sync failed and project model wasn't updated, the user will still see outputs from the previous sync and code won't be red.
          deleteUnusedHardLinks(hardLinks)
        }
        refreshCacheDir()
      }
      finally {
        hardLinksDuringSync.clear()
        missingFilesDuringSync.clear()
      }
    }
  }

  /**
   * Updates the VFS with all changes in [cacheDir] in one refresh session.
   * The file watcher does not watch [cacheDir] (BAZEL-3612), so no file in it is dirty.
   * A recursive refresh skips a file that is not dirty, so [cacheDir] is marked dirty first.
   */
  private suspend fun refreshCacheDir() {
    val cacheDirFile = withContext(Dispatchers.IO) {
      VirtualFileManager.getInstance().refreshAndFindFileByNioPath(cacheDir)
    } ?: return
    VfsUtil.markDirty(/* recursive = */ true, /* reloadChildren = */ false, cacheDirFile)
    RefreshQueue.getInstance().refresh(recursive = true, listOf(cacheDirFile))
  }

  override fun resolveCachedPath(fileOrDir: Path): Path = fileOrDir.rebaseOrNull(from = bazelOutputBase, to = cacheDir) ?: fileOrDir

  override suspend fun findPreparedOutputFile(originalFile: Path): Path? =
    hardLinksDuringSync[originalFile]?.await()?.path ?: originalFile.takeIf { it in missingFilesDuringSync }

  /**
   * Deletes each file and directory in [cacheDir] that the sync did not use.
   *
   * A used path is a hard link of this sync, or a directory that contains one.
   * The directories must count as used, because the cleanup would delete them together with the hard links in them.
   * Each unused path is then a child of a used directory, so the cleanup lists the children of the used directories only.
   * It deletes an unused directory with all its contents.
   */
  private suspend fun deleteUnusedHardLinks(hardLinks: List<HardLink>) = withContext(Dispatchers.IO) {
    val pathsUsedDuringSync = hardLinks.asSequence()
      .filterNot { it.failed }
      .flatMap { hardLink -> generateSequence(hardLink.path) { it.parent }.takeWhile { it != cacheDir } }
      .plusElement(cacheDir)  // plus() would add the name elements of the path, because Path is Iterable
      .toHashSet()

    val usedDirectories = pathsUsedDuringSync.filter { it.isDirectory(LinkOption.NOFOLLOW_LINKS) }
    val unusedPaths = usedDirectories
      .flatMap { it.listDirectoryEntries() }
      .filterNot { it in pathsUsedDuringSync }
    unusedPaths.forEach(NioFiles::deleteRecursively)

    // Drop the old cache directories because the name is changed. Delete this code in 26.2
    NioFiles.deleteRecursively(project.getProjectDataPath("bazelOutputFilesHardLinks"))
    NioFiles.deleteRecursively(project.getProjectDataPath("bazel-out-hardlink"))
  }

  companion object {
    private val logger = logger<DefaultBazelOutputFileHardLinks>()
    private val limitedDispatcher = Dispatchers.IO.limitedParallelism(8)
  }
}
