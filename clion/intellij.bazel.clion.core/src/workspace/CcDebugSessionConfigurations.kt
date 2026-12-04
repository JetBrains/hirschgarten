package org.jetbrains.bazel.clion.workspace

import com.intellij.openapi.application.edtWriteAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.util.concurrency.annotations.RequiresWriteLock
import com.jetbrains.cidr.lang.workspace.OCWorkspace
import com.jetbrains.cidr.lang.workspace.OCWorkspaceModificationTrackersImpl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey

/**
 * Holds the targets of the build of the last debug session. [CcDebugSessionChooser] selects a resolve configuration
 * that holds one of them.
 *
 * The state lives as long as the project is open, or until the user selects or changes a run configuration.
 * A sync does not clear it, because a target that the new import does not contain matches no resolve configuration.
 */
@ApiStatus.Internal
@Service(Service.Level.PROJECT)
class CcDebugSessionConfigurations(private val project: Project, private val coroutineScope: CoroutineScope) {

  /** The debugged target comes first, followed by the other targets in its build. */
  @Volatile
  var targets: List<WorkspaceTargetKey> = emptyList()
    private set

  @Volatile
  private var debugSessionRevision = 0L

  /** Stores the targets of a new debug session and tells the resolution engine to select the resolve configurations again. */
  suspend fun update(newTargets: List<WorkspaceTargetKey>) {
    val distinct = newTargets.distinct()

    edtWriteAction {
      // A new debug session can publish the same targets as the previous session.
      debugSessionRevision++
      if (distinct != targets) setTargets(distinct)
    }
  }

  /** Forgets the debug session and tells the resolution engine to select the resolve configurations again. */
  internal fun forgetDebugSession() {
    val revision = debugSessionRevision
    coroutineScope.launch {
      edtWriteAction {
        // do not clear if a newer target set has already been established
        if (revision == debugSessionRevision) setTargets(emptyList())
      }
    }
  }

  @RequiresWriteLock
  private fun setTargets(newTargets: List<WorkspaceTargetKey>) {
    val trackers = OCWorkspace.getInstance(project).modificationTrackers as OCWorkspaceModificationTrackersImpl
    targets = newTargets
    trackers.fireSelectedResolveConfigurationChanged()
  }

  companion object {
    fun getInstance(project: Project): CcDebugSessionConfigurations = project.service()
  }
}
