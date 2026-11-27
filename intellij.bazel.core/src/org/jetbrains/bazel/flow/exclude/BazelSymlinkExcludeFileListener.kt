package org.jetbrains.bazel.flow.exclude

import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.io.toNioPathOrNull
import com.intellij.openapi.vfs.AfterEventShouldBeFiredBeforeOtherListeners
import com.intellij.openapi.vfs.AsyncFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.commons.symlinks.BazelConvenienceSymlinksScanner
import org.jetbrains.bazel.config.isBazelProject
import org.jetbrains.bazel.config.rootDir
import java.nio.file.Path

@ApiStatus.Internal
class BazelSymlinkExcludeFileListener : AsyncFileListener {
  override fun prepareChange(events: List<VFileEvent>): AsyncFileListener.ChangeApplier? {
    val project2Paths = events
      .asSequence()
      .filterIsInstance<VFileCreateEvent>()
      .filter { it.attributes?.isSymLink ?: false }
      .flatMap { it.toListOfProjectAndPath() }
      .groupBy({ it.project }, { it.path })
      .mapNotNull { (project, paths) ->
        val scanner = BazelConvenienceSymlinksScanner(project.rootDir.toNioPath())
        val bazelSymlinks = paths.filter { scanner.isBazelSymlink(it) }
        if (bazelSymlinks.isEmpty()) null else project to bazelSymlinks
      }
    if (project2Paths.isEmpty()) return null
    return object : AsyncFileListener.ChangeApplier, AfterEventShouldBeFiredBeforeOtherListeners {
      // An entity excludes a new file only when the file is in the VFS, so the entities are written after the change.
      override fun afterVfsChange() {
        for ((project, paths) in project2Paths) {
          val bazelSymlinkExcludeService = BazelSymlinkExcludeService.getInstance(project)
          bazelSymlinkExcludeService.addBazelSymlinksToExclude(paths.toSet())
        }
      }
    }
  }

  private fun VFileCreateEvent.toListOfProjectAndPath(): List<ProjectAndPath> {
    val nioPath = path.toNioPathOrNull() ?: return emptyList()
    val projects = findProjectsByFilePath(nioPath)
    return projects.map { ProjectAndPath(it, nioPath) }
  }

  private fun findProjectsByFilePath(path: Path): List<Project> =
    ProjectManager.getInstance().openProjects
      .filter { project ->
        if (project.isDisposed || !project.isBazelProject) {
          return@filter false
        }
        // we can't use content roots, etc. because from the observations it turns out that
        // an event can be dispatched when a project doesn't have any modules or content roots.
        val projectBasePath = project.basePath?.toNioPathOrNull() ?: return@filter false
        path.startsWith(projectBasePath)
      }

  private data class ProjectAndPath(val project: Project, val path: Path)
}
