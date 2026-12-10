package org.jetbrains.bazel.sync

import com.intellij.openapi.project.Project
import org.jetbrains.bazel.startup.utils.BazelProjectActivity

internal class BazelEnvironmentStartupActivity : BazelProjectActivity() {
  override suspend fun executeForBazelProject(project: Project) {
    BazelEnvironmentService.getInstance(project)  // Make sure environmentDeferred starts its calculation ASAP
  }
}
