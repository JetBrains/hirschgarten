package org.jetbrains.bazel.clion.workspace

import com.intellij.execution.RunManager
import com.intellij.execution.RunManagerListener
import com.intellij.execution.RunnerAndConfigurationSettings
import com.intellij.openapi.project.Project
import org.jetbrains.bazel.config.isBazelProject

/** Makes [CcDebugSessionChooser] select again when the user selects or changes the run configuration. */
internal class CcRunConfigurationListener(private val project: Project) : RunManagerListener {
  override fun runConfigurationSelected(settings: RunnerAndConfigurationSettings?) {
    forgetDebugSession()
  }

  override fun runConfigurationChanged(settings: RunnerAndConfigurationSettings) {
    if (RunManager.getInstanceIfCreated(project)?.selectedConfiguration == settings) forgetDebugSession()
  }

  private fun forgetDebugSession() {
    if (!project.isBazelProject) return
    CcDebugSessionConfigurations.getInstance(project).forgetDebugSession()
  }
}
