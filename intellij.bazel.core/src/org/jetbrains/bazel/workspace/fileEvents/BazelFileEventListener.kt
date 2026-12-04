package org.jetbrains.bazel.workspace.fileEvents

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.ProjectBulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.config.isBazelProject
import org.jetbrains.bazel.coroutines.BazelCoroutineService

/**
 * Passes the VFS events of a Bazel project to [BazelFileEventProcessor].
 *
 * A project listener gets an event for each cached file in a deleted directory, so the processor sees each deleted source.
 */
@ApiStatus.Internal
class BazelFileEventListener : ProjectBulkFileListener {
  override fun afterVfsChange(events: List<VFileEvent>, project: Project) {
    if (!project.isBazelProject) return

    BazelCoroutineService.getInstance(project).start {
      BazelFileEventProcessor.getInstance(project).enqueue(events)
    }
  }
}
