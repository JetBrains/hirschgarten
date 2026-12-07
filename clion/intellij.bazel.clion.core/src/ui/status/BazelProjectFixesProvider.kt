package org.jetbrains.bazel.clion.ui.status

import com.intellij.clion.projectStatus.popup.ProjectFixesProvider
import com.intellij.clion.projectStatus.popup.asProjectFixAction
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.application.readAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import org.jetbrains.bazel.config.isBazelProject
import org.jetbrains.bazel.ui.status.ResyncSourceFileAction
import org.jetbrains.bazel.ui.status.showAsUnsyncedSourceFile

/** Adds the Bazel actions for an unsynced C/C++ file to the CLion project status banner. See [CcFileStatusDecorator]. */
internal class BazelProjectFixesProvider : ProjectFixesProvider {
  override suspend fun collectFixes(project: Project, file: VirtualFile?, context: DataContext): List<AnAction> {
    if (file == null || !project.isBazelProject) return emptyList()
    if (!readAction { showAsUnsyncedSourceFile(project, file) }) return emptyList()
    return listOfNotNull(
      ResyncSourceFileAction(file).asProjectFixAction(priority = RESYNC_PRIORITY),
      ActionManager.getInstance().getAction(OPEN_PROJECT_VIEW_ACTION_ID)?.asProjectFixAction(),
    )
  }
}

/** The banner selects the preferred fix only if one fix has the highest priority. This priority is higher than other build systems. */
private const val RESYNC_PRIORITY = 110

private const val OPEN_PROJECT_VIEW_ACTION_ID = "Bazel.OpenProjectViewFile"
