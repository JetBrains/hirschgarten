package org.jetbrains.bazel.run.debugInfo

import com.intellij.diagnostic.rethrowControlFlowException
import com.intellij.execution.ExecutionException
import com.intellij.execution.RunCanceledByUserException
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.diagnostic.fileLogger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.NlsSafe
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.annotations.TestOnly
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.languages.projectview.findProjectViewFile
import org.jetbrains.bazel.languages.projectview.openProjectViewAtBuildFlags
import org.jetbrains.bazel.languages.starlark.repomapping.toShortString

private const val DEFAULT_PROJECT_VIEW_NAME = ".projectview"

private const val DISMISSED_KEY = "bazel.cc.debug.info.dialog.dismissed"

private val TEST_HANDLER_KEY = Key.create<DebugInfoDialogTestHandler>("bazel.debug.info.dialog.test.handler")

private val LOG = fileLogger()

internal enum class DebugInfoDecision { CONTINUE, RETRY_WITH_DBG }

/** Answers the debug info dialog in a test. */
@ApiStatus.Internal
interface DebugInfoDialogTestHandler {

  /** @param canUseDbg true if the dialog shows the option to set `--compilation_mode=dbg` */
  fun choose(result: DebugInfoCheckResult, canUseDbg: Boolean): DebugInfoChoice
}

/** Sets the [handler] that answers the debug info dialog of the project. Null shows the dialog again. */
@TestOnly
@ApiStatus.Internal
fun setDebugInfoDialogHandlerInTests(project: Project, handler: DebugInfoDialogTestHandler?) {
  project.putUserData(TEST_HANDLER_KEY, handler)
}

private fun isDebugInfoDialogDismissed(project: Project): Boolean {
  return PropertiesComponent.getInstance(project).getBoolean(DISMISSED_KEY)
}

/** Hides the debug info dialog for the project from now on. */
private fun dismissDebugInfoDialog(project: Project) {
  PropertiesComponent.getInstance(project).setValue(DISMISSED_KEY, true)
}

/**
 * Asks the user how to continue after the debug info check of a language found issues. Does not ask if the user
 * dismissed the dialog for the project. Throws [RunCanceledByUserException] if the user aborts the debug session.
 *
 * @param result null if the check did not run
 * @param allowRetry false hides the option to retry with `--compilation_mode=dbg`
 */
@Throws(ExecutionException::class)
internal suspend fun resolveDebugInfoIssues(
  project: Project,
  label: Label,
  result: DebugInfoCheckResult?,
  allowRetry: Boolean,
): DebugInfoDecision {
  if (result == null || result.issues.isEmpty() || isDebugInfoDialogDismissed(project)) {
    return DebugInfoDecision.CONTINUE
  }

  // the quick fix writes to the project view file, thus it needs the file
  val projectViewFile = findProjectViewFile(project)
  val canUseDbg = allowRetry && projectViewFile != null && result.isFixableByCompilationMode

  return when (askDebugInfoChoice(project, label, result, projectViewFile?.name ?: DEFAULT_PROJECT_VIEW_NAME, canUseDbg)) {
    DebugInfoChoice.DEBUG_ANYWAY -> DebugInfoDecision.CONTINUE
    DebugInfoChoice.ALWAYS_DEBUG -> {
      dismissDebugInfoDialog(project)
      DebugInfoDecision.CONTINUE
    }
    DebugInfoChoice.USE_DBG -> DebugInfoDecision.RETRY_WITH_DBG
    DebugInfoChoice.OPEN_PROJECT_VIEW -> {
      if (projectViewFile != null) openProjectViewAtBuildFlags(project, projectViewFile)
      throw RunCanceledByUserException()
    }
    DebugInfoChoice.CANCEL -> throw RunCanceledByUserException()
  }
}

/**
 * Asks the user to configure the project for debugging after the debug info check found targets without debug info.
 *
 * @param projectViewFileName the name of the project view file that the dialog links to
 * @param canUseDbg true shows the option to set `--compilation_mode=dbg`
 */
private suspend fun askDebugInfoChoice(
  project: Project,
  mainTarget: Label,
  result: DebugInfoCheckResult,
  projectViewFileName: @NlsSafe String,
  canUseDbg: Boolean,
): DebugInfoChoice {
  project.getUserData(TEST_HANDLER_KEY)?.let { return it.choose(result, canUseDbg) }

  return try {
    showDebugInfoDialog(project, mainTarget.toShortString(project), result, projectViewFileName, canUseDbg)
  }
  catch (e: Throwable) {
    rethrowControlFlowException(e)
    LOG.warn("Could not show the debug info dialog", e)
    DebugInfoChoice.DEBUG_ANYWAY
  }
}
