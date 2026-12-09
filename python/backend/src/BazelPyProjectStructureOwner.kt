package com.intellij.bazel.python.backend

import com.intellij.openapi.project.Project
import com.intellij.python.pyproject.model.spi.PyProjectStructureOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.bazel.commons.constants.Constants
import org.jetbrains.bazel.config.isBazelProject
import java.nio.file.Path
import kotlin.io.path.isRegularFile

/**
 * Bazel owns the structure of a Bazel project, so the `pyproject.toml` model of the Python plugin stays off there.
 *
 * A project counts when the Bazel plugin manages it, or when its root holds a Bazel workspace file. The second case
 * covers a Bazel repository that the IDE opens as a JPS project.
 */
internal class BazelPyProjectStructureOwner : PyProjectStructureOwner {
  override suspend fun ownsProjectStructure(project: Project): Boolean {
    if (project.isBazelProject) return true
    val root = project.basePath?.let { Path.of(it) } ?: return false
    return withContext(Dispatchers.IO) {
      Constants.WORKSPACE_FILE_NAMES.any { root.resolve(it).isRegularFile() }
    }
  }
}
