package org.jetbrains.bazel.test.framework

import com.intellij.openapi.project.Project
import java.util.ServiceLoader

/**
 * Runs after each sync of the Bazel test fixtures, before the test continues.
 *
 * A test module registers an implementation in `META-INF/services`. So the fixtures can wait for the state of a language
 * plugin, and this module does not depend on that plugin.
 */
interface BazelTestSyncListener {
  suspend fun syncFinished(project: Project)

  companion object {
    private val listeners: List<BazelTestSyncListener> by lazy {
      ServiceLoader.load(BazelTestSyncListener::class.java, BazelTestSyncListener::class.java.classLoader).toList()
    }

    internal suspend fun syncFinished(project: Project) {
      for (listener in listeners) {
        listener.syncFinished(project)
      }
    }
  }
}
