package org.jetbrains.bazel.sync

import com.intellij.openapi.Disposable
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.VirtualFileVisitor
import com.intellij.openapi.vfs.impl.local.LocalFileSystemImpl
import com.intellij.openapi.vfs.local.FileWatcherNotificationSink
import com.intellij.openapi.vfs.local.PluggableFileWatcher
import com.intellij.openapi.vfs.newvfs.NewVirtualFile
import com.intellij.openapi.vfs.newvfs.RefreshQueue
import com.intellij.testFramework.ExtensionTestUtil
import com.intellij.testFramework.common.timeoutRunBlocking
import com.intellij.testFramework.junit5.TestDisposable
import com.intellij.util.io.createDirectories
import com.intellij.util.io.delete
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.bazel.sync.workspace.mapper.normal.DefaultBazelOutputFileHardLinks
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.testproject.bazelInfo
import org.jetbrains.bazel.test.framework.testproject.testBazelProjectFixture
import org.junit.jupiter.api.Test
import java.nio.file.attribute.FileTime
import kotlin.io.path.setLastModifiedTime
import kotlin.io.path.writeText

@BazelTestApplication
internal class BazelOutFileHardLinksVfsRefreshTest {
  private val testBazel by testBazelProjectFixture()

  @Test
  fun `hard link changes are visible in the VFS when a file watcher is operational`(@TestDisposable disposable: Disposable): Unit =
    timeoutRunBlocking {
      val info = testBazel.bazelInfo
      val links = DefaultBazelOutputFileHardLinks(testBazel.project, info)
      val fileManager = VirtualFileManager.getInstance()
      val bin = info.execRoot.resolve("bazel-out/k8-fastbuild/bin/pkg").createDirectories()
      val first = bin.resolve("first.jar").also { it.writeText("first") }
      val second = bin.resolve("second.jar").also { it.writeText("second") }

      links.onBeforeSync()
      val firstLink = checkNotNull(links.createOutputFileHardLink(first))
      links.onBeforeProjectModelUpdate()
      links.onAfterSync(true)

      val cacheDirFile = checkNotNull(fileManager.refreshAndFindFileByNioPath(links.cacheDir)) as NewVirtualFile
      val firstVFile = checkNotNull(fileManager.findFileByNioPath(firstLink)) as NewVirtualFile
      assertThat(VfsUtilCore.loadText(firstVFile)).isEqualTo("first")
      VfsUtilCore.visitChildrenRecursively(
        cacheDirFile,
        object : VirtualFileVisitor<Any>() {
          override fun visitFile(file: VirtualFile): Boolean {
            file.children
            return true
          }
        },
      )
      RefreshQueue.getInstance().refresh(recursive = true, listOf(cacheDirFile))
      assertThat(cacheDirFile.isDirty).isFalse()
      assertThat(firstVFile.isDirty).isFalse()

      // Simulate an operational file watcher that does not watch the hard-link cache directory (BAZEL-3612)
      val localFs = LocalFileSystem.getInstance() as LocalFileSystemImpl
      ExtensionTestUtil.maskExtensions(PluggableFileWatcher.EP_NAME, listOf(OperationalFileWatcher()), disposable)
      assertThat(localFs.fileWatcher.isOperational).isTrue()

      first.delete()
      first.writeText("first, rebuilt")
      first.setLastModifiedTime(FileTime.fromMillis(1_700_000_000_000))

      links.onBeforeSync()
      links.createOutputFileHardLinks(listOf(first, second))
      links.onBeforeProjectModelUpdate()

      val secondLink = links.resolveCachedPath(second)
      assertThat(VfsUtilCore.loadText(checkNotNull(fileManager.findFileByNioPath(firstLink))))
        .describedAs("rebuilt hard link content in VFS before project model update")
        .isEqualTo("first, rebuilt")
      assertThat(fileManager.findFileByNioPath(secondLink))
        .describedAs("new hard link in VFS before project model update")
        .isNotNull()

      links.onAfterSync(true)
      assertThat(VfsUtilCore.loadText(checkNotNull(fileManager.findFileByNioPath(firstLink))))
        .isEqualTo("first, rebuilt")
      assertThat(VfsUtilCore.loadText(checkNotNull(fileManager.findFileByNioPath(secondLink))))
        .isEqualTo("second")

      links.onBeforeSync()
      links.createOutputFileHardLink(first)
      links.onAfterSync(true)
      assertThat(fileManager.findFileByNioPath(secondLink))
        .describedAs("deleted hard link in VFS after cleanup")
        .isNull()
    }
}

private class OperationalFileWatcher : PluggableFileWatcher() {
  override fun initialize(notificationSink: FileWatcherNotificationSink) = Unit

  override fun dispose() = Unit

  override fun isOperational(): Boolean = true

  override fun isSettingRoots(): Boolean = false

  override fun setWatchRoots(
    recursive: List<String>,
    flat: List<String>,
    shuttingDown: Boolean,
  ) = Unit

  override fun startup() = Unit

  override fun shutdown() = Unit
}
