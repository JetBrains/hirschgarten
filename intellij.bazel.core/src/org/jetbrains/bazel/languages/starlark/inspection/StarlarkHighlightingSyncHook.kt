package org.jetbrains.bazel.languages.starlark.inspection

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.openapi.application.readAction
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.psi.PsiManager
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.sync.ProjectPostSyncHook

/**
 * Restarts the highlighting of the open Starlark files after each sync.
 *
 * It invalidates Starlark files inspections which depend on sync result
 * e.g. [StarlarkInvalidTypeSyntaxInspection] depends on [org.jetbrains.bazel.commons.BazelInfo]
 */
internal class StarlarkHighlightingSyncHook : ProjectPostSyncHook {
  override suspend fun onPostSync(environment: ProjectPostSyncHook.ProjectPostSyncHookEnvironment) {
    val project = environment.project
    readAction {
      val psiManager = PsiManager.getInstance(project)
      val daemon = DaemonCodeAnalyzer.getInstance(project)
      for (file in FileEditorManager.getInstance(project).openFilesWithRemotes.distinct()) {
        if (!file.isValid) continue
        val psiFile = psiManager.findFile(file) as? StarlarkFile ?: continue
        daemon.restart(psiFile, "Bazel sync finished")
      }
    }
  }
}
