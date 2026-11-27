package org.jetbrains.bazel.test.compat

import com.intellij.idea.AppMode
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.PathManager
import java.nio.file.Path

object PluginTestsCompat {
  const val isHirschgarten: Boolean = false

  private const val BAZEL_RELATIVE_PATH = "plugins/bazel"

  /** The home of a dev build is in `out/dev-run` of the checkout. The dev build gives the checkout root. */
  val bazelPluginPath: Path by lazy {
    val root = AppMode.getDevIdeaProjectDir()?.let { Path.of(it) } ?: PathManager.getHomeDir()
    root.resolve(BAZEL_RELATIVE_PATH)
  }

  fun setupTestSuite(disposable: Disposable) {
    
  }
}
