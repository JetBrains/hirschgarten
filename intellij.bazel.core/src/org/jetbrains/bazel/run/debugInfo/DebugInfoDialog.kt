package org.jetbrains.bazel.run.debugInfo

import com.intellij.openapi.application.EDT
import com.intellij.openapi.editor.colors.EditorFontType
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.OptionAction
import com.intellij.openapi.util.NlsSafe
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.TopGap
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.builder.rows
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.annotations.Nls
import org.jetbrains.bazel.config.BazelPluginBundle
import javax.swing.Action
import javax.swing.JComponent

private const val USE_DBG_EXIT_CODE = DialogWrapper.NEXT_USER_EXIT_CODE
private const val DEBUG_ANYWAY_EXIT_CODE = DialogWrapper.NEXT_USER_EXIT_CODE + 1
private const val OPEN_PROJECT_VIEW_EXIT_CODE = DialogWrapper.NEXT_USER_EXIT_CODE + 2
private const val ALWAYS_DEBUG_EXIT_CODE = DialogWrapper.NEXT_USER_EXIT_CODE + 3

private const val DETAILS_ROWS = 10

// with the default word wrap, the long instruction makes the dialog narrow and tall
private const val INSTRUCTION_LINE_LENGTH = 100

/** Asks the user to configure the project for debugging. The debug info check found targets without debug info. */
internal suspend fun showDebugInfoDialog(
  project: Project,
  targetName: @NlsSafe String,
  result: DebugInfoCheckResult,
  projectViewFileName: @NlsSafe String,
  canUseDbg: Boolean,
): DebugInfoChoice {
  return withContext(Dispatchers.EDT) {
    val dialog = DebugInfoDialog(project, targetName, result, projectViewFileName, canUseDbg)
    dialog.show()

    when (dialog.exitCode) {
      OPEN_PROJECT_VIEW_EXIT_CODE -> DebugInfoChoice.OPEN_PROJECT_VIEW
      USE_DBG_EXIT_CODE -> DebugInfoChoice.USE_DBG
      DEBUG_ANYWAY_EXIT_CODE -> DebugInfoChoice.DEBUG_ANYWAY
      ALWAYS_DEBUG_EXIT_CODE -> DebugInfoChoice.ALWAYS_DEBUG
      else -> DebugInfoChoice.CANCEL
    }
  }
}

private class DebugInfoDialog(
  project: Project,
  private val targetName: @NlsSafe String,
  private val result: DebugInfoCheckResult,
  private val projectViewFileName: @NlsSafe String,
  private val canUseDbg: Boolean,
) : DialogWrapper(project) {

  @Suppress("DialogTitleCapitalization") // dbg is a Bazel value
  private val useDbgAction = DialogWrapperExitAction(BazelPluginBundle.message("debug.info.dialog.use.dbg"), USE_DBG_EXIT_CODE)
  private val debugAnywayAction = DebugAnywayAction()

  init {
    title = BazelPluginBundle.message("debug.info.dialog.title")

    // the quick fix is the primary action if there is one
    (if (canUseDbg) useDbgAction else debugAnywayAction).putValue(DEFAULT_ACTION, true)

    init()
  }

  override fun createCenterPanel(): JComponent = panel {
    row {
      text(BazelPluginBundle.message("debug.info.dialog.header", targetName))
    }
    row {
      text(issuesMessage(result), INSTRUCTION_LINE_LENGTH)
    }

    row {
      text(BazelPluginBundle.message("debug.info.dialog.instruction", projectViewFileName), INSTRUCTION_LINE_LENGTH) {
        close(OPEN_PROJECT_VIEW_EXIT_CODE)
      }
    }.topGap(TopGap.SMALL)

    collapsibleGroup(BazelPluginBundle.message("debug.info.dialog.details")) {
      row {
        textArea()
          .rows(DETAILS_ROWS)
          .align(Align.FILL)
          .applyToComponent {
            isEditable = false
            font = EditorFontType.getGlobalPlainFont()
            text = result.issues.joinToString("\n")
            caretPosition = 0
          }
      }.resizableRow()
    }.apply {
      // with dbg the cause is in the flags, thus the details are the only hint
      expanded = !result.isFixableByCompilationMode
      packWindowHeight = true
    }
  }

  override fun createActions(): Array<Action> {
    return listOfNotNull(useDbgAction.takeIf { canUseDbg }, cancelAction).toTypedArray()
  }

  // to continue without a fix is the alternative to the actions on the right
  override fun createLeftSideActions(): Array<Action> {
    return arrayOf(debugAnywayAction)
  }

  /** Continues the debug session. The option also hides the dialog for the project from now on. */
  private inner class DebugAnywayAction :
    DialogWrapperExitAction(BazelPluginBundle.message("debug.info.dialog.debug.anyway"), DEBUG_ANYWAY_EXIT_CODE), OptionAction {

    override fun getOptions(): Array<Action> {
      return arrayOf(DialogWrapperExitAction(BazelPluginBundle.message("debug.info.dialog.debug.always"), ALWAYS_DEBUG_EXIT_CODE))
    }
  }
}

/** Counts the targets without debug info. Names the compilation mode as the cause if a target is known to be built without dbg. */
private fun issuesMessage(result: DebugInfoCheckResult): @Nls String {
  return when (result.targetsWithoutDbgCount) {
    0 -> BazelPluginBundle.message("debug.info.dialog.targets", result.targetsWithoutDebugInfoCount)
    result.targetsWithoutDebugInfoCount -> BazelPluginBundle.message("debug.info.dialog.targets.all.not.dbg", result.targetsWithoutDebugInfoCount)
    else -> BazelPluginBundle.message(
      "debug.info.dialog.targets.some.not.dbg",
      result.targetsWithoutDebugInfoCount,
      result.targetsWithoutDbgCount,
    )
  }
}
