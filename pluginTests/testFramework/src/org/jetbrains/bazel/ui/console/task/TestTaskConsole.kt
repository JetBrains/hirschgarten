package org.jetbrains.bazel.ui.console.task

import com.intellij.build.BuildProgressListener
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.Project
import org.jetbrains.bazel.action.SuspendableAction
import org.jetbrains.bazel.ui.console.BaseTaskConsole

class TestTaskConsole(
  project: Project,
  taskView: BuildProgressListener,
  basePath: String,
  private val errorsAsWarnings: Boolean = false,
) : BaseTaskConsole(project, basePath, taskView) {
  override val showOutputErrorsAsWarnings: Boolean
    get() = errorsAsWarnings

  override fun calculateRedoAction(redoAction: (suspend () -> Unit)?): AnAction =
    object : SuspendableAction({ "test" }) {
      override suspend fun actionPerformed(project: Project, e: AnActionEvent) {}

      override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT
    }
}
