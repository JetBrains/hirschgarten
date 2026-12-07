package org.jetbrains.bazel.clion.ui.status

import com.intellij.clion.projectStatus.listeners.requestProjectStatusUpdate
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.jetbrains.cidr.lang.OCFileTypeHelpers
import com.jetbrains.cidr.lang.workspace.OCWorkspace
import org.jetbrains.bazel.ui.status.BazelFileStatusDecorator
import org.jetbrains.bazel.ui.status.FileStatusModifier
import org.jetbrains.bazel.ui.status.isNotInSyncedTarget
import java.util.function.Function
import javax.swing.JComponent

/**
 * Shows an unsynced C/C++ file in the CLion project status banner, not in the Bazel banner.
 * [BazelProjectFixesProvider] adds the Bazel actions to the CLion banner.
 * The editor tab and the project tree keep the Bazel presentation.
 */
internal class CcFileStatusDecorator : BazelFileStatusDecorator {

  override fun isApplicable(project: Project, file: VirtualFile): Boolean {
    return OCFileTypeHelpers.isSourceFile(file.name) || OCFileTypeHelpers.isHeaderFile(file.name)
  }

  /** A file in a resolve configuration of any build system, e.g. CMake, is not unsynced. */
  override fun isUnsynced(project: Project, file: VirtualFile): Boolean {
    return isNotInSyncedTarget(project, file) && OCWorkspace.getInstance(project).getConfigurationsForFile(file).isEmpty()
  }

  override val editorNotification: FileStatusModifier<Function<in FileEditor, out JComponent?>?> = FileStatusModifier { _, _ -> null }

  override fun refreshPresentation(project: Project) {
    project.requestProjectStatusUpdate()
  }
}
