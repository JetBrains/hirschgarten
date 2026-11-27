package org.jetbrains.bazel.python

import com.intellij.openapi.project.Project
import com.intellij.python.pyproject.model.evolution.EvoPyProjectModel
import org.jetbrains.bazel.test.framework.BazelTestSyncListener

/** Waits until the snapshot holds the interpreters of the synced Python modules. Python code insight reads it. */
internal class PythonInterpretersSyncListener : BazelTestSyncListener {
  override suspend fun syncFinished(project: Project) {
    EvoPyProjectModel.getInstance(project).awaitCurrentInterpreters()
  }
}
