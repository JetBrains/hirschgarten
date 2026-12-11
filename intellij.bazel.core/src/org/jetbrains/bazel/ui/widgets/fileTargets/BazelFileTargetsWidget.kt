package org.jetbrains.bazel.ui.widgets.fileTargets

import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.serviceAsync
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.ListPopup
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.NlsSafe
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.openapi.wm.StatusBarWidgetFactory
import com.intellij.openapi.wm.impl.status.EditorBasedStatusBarPopup
import com.intellij.openapi.wm.impl.status.widget.StatusBarWidgetsManager
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.assets.BazelPluginIcons
import org.jetbrains.bazel.config.BazelPluginBundle
import org.jetbrains.bazel.config.isBazelProject
import org.jetbrains.bazel.debug.actions.StarlarkDebugAction
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.languages.starlark.repomapping.toShortString
import org.jetbrains.bazel.runnerAction.BuildTargetAction
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceConfiguration
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceConfigurationId
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import org.jetbrains.bazel.sync.workspace.snapshot.configurationPresentableNames
import org.jetbrains.bazel.sync.workspace.snapshot.targetPresentableText
import org.jetbrains.bazel.target.TargetStorage
import org.jetbrains.bazel.target.getTargetInfo
import org.jetbrains.bazel.target.targetStorage
import org.jetbrains.bazel.ui.gutters.getExecutorActions
import org.jetbrains.bazel.ui.widgets.BazelJumpToBuildFileAction
import org.jetbrains.bazel.ui.widgets.tool.window.actions.CopyTargetIdAction
import org.jetbrains.bsp.protocol.BuildTargetInfo
import javax.swing.Icon

/**
 * Make sure this id matches the one of the extension registration <statusBarWidgetFactory/> in the plugin.xml file
 */
private const val WIDGET_ID = "BazelFileTargetsWidget"

internal class BazelFileTargetsWidget(project: Project) : EditorBasedStatusBarPopup(project, false) {
  override fun ID(): String = WIDGET_ID

  override fun getWidgetState(file: VirtualFile?): WidgetState =
    if (file == null) {
      inactiveWidgetState(BazelPluginIcons.bazel)
    } else {
      activeWidgetStateIfIncludedInAnyTargetOrInactiveState(file, BazelPluginIcons.bazel)
    }

  private fun activeWidgetStateIfIncludedInAnyTargetOrInactiveState(file: VirtualFile, icon: Icon): WidgetState {
    val targets = project.targetStorage.getTargetsForFile(file)
    return if (targets.isEmpty()) {
      inactiveWidgetState(icon)
    } else {
      activeWidgetState(targets.first(), icon)
    }
  }

  private fun inactiveWidgetState(icon: Icon): WidgetState {
    val state = WidgetState(BazelPluginBundle.message("widget.tooltip.text.inactive"), "", false)
    state.icon = icon

    return state
  }

  private fun activeWidgetState(loadedTarget: Label, icon: Icon): WidgetState {
    val toolTip = BazelPluginBundle.message("widget.tooltip.text.active", loadedTarget.toShortString(project))
    val state = WidgetState(toolTip, loadedTarget.targetName, true)
    state.icon = icon

    return state
  }

  override fun createPopup(context: DataContext): ListPopup {
    val file = CommonDataKeys.VIRTUAL_FILE.getData(context)!!
    val group = calculatePopupGroup(file)
    val mnemonics = JBPopupFactory.ActionSelectionAid.MNEMONICS
    val title = BazelPluginBundle.message("widget.title", file.name)

    return JBPopupFactory.getInstance().createActionGroupPopup(title, group, context, mnemonics, true)
  }

  private fun calculatePopupGroup(file: VirtualFile): ActionGroup {
    val targetStorage = project.targetStorage
    val entries = fileTargetEntries(targetStorage.getTargetKeysForFile(file), targetStorage::getConfiguration)
    val executableEntries = (targetStorage.getExecutableTargetsForFile(file) - entries.map { it.label }.toSet())
      .map { FileTargetEntry(it, configurationName = null) }

    val targets = entries.mapNotNull { it.calculatePopupGroup(targetStorage) }
    val executableTargets = executableEntries.mapNotNull { it.calculatePopupGroup(targetStorage) }

    return DefaultActionGroup().also {
      it.addAll(targets)
      if (targets.isNotEmpty() && executableTargets.isNotEmpty()) it.addSeparator()
      it.addAll(executableTargets)
    }
  }

  private fun FileTargetEntry.calculatePopupGroup(targetStorage: TargetStorage): ActionGroup? {
    val info = targetStorage.getTargetInfo(label) ?: return null
    return info.calculatePopupGroup(popupGroupName(info.id))
  }

  private fun BuildTargetInfo.calculatePopupGroup(name: @NlsSafe String): ActionGroup =
    createActionGroup(name).also {
      it.add(CopyTargetIdAction.FromTargetInfo(this))
      it.addSeparator()
      it.add(BuildTargetAction(id))
      it.addAll(getExecutorActions(project, this))
      it.addSeparator()
      it.add(BazelJumpToBuildFileAction.NonXmlRegistered({ this }))
      it.add(StarlarkDebugAction(this.id))
    }

  private fun FileTargetEntry.popupGroupName(canonicalLabel: Label): @NlsSafe String =
    targetPresentableText(canonicalLabel.toShortString(project), configurationName)

  private fun createActionGroup(name: String) =
    DefaultActionGroup(name, true)
      .apply { templatePresentation.setText(name, false) } // BAZEL-3104 - do not parse label as mnemonic text

  override fun createInstance(project: Project): StatusBarWidget = BazelFileTargetsWidget(project)
}

/**
 * One row of the file targets popup.
 *
 * @property configurationName The name of the configuration, or `null` when no other row has the same label
 */
@ApiStatus.Internal
data class FileTargetEntry(val label: Label, val configurationName: String?)

/**
 * Returns one entry for each key in [keys], in the order of the first key of each label.
 * An entry gets a configuration name only when two or more keys have the same label.
 * [configurationPresentableNames] gives the names.
 */
@ApiStatus.Internal
fun fileTargetEntries(
  keys: List<WorkspaceTargetKey>,
  configuration: (WorkspaceConfigurationId) -> WorkspaceConfiguration?,
): List<FileTargetEntry> =
  keys.distinct().groupBy { it.label }.flatMap { (label, labelKeys) ->
    val configurationNames =
      if (labelKeys.size == 1) listOf(null)
      else configurationPresentableNames(labelKeys.map { it.configuration }, configuration)
    configurationNames.map { FileTargetEntry(label, it) }
  }

internal class BazelFileTargetsWidgetFactory : StatusBarWidgetFactory {
  override fun getId(): String = WIDGET_ID

  override fun getDisplayName(): String = BazelPluginBundle.message("widget.factory.display.name")

  override fun isAvailable(project: Project): Boolean = project.isBazelProject

  override fun createWidget(project: Project): StatusBarWidget = BazelFileTargetsWidget(project)

  override fun disposeWidget(widget: StatusBarWidget) {
    Disposer.dispose(widget)
  }

  override fun canBeEnabledOn(statusBar: StatusBar): Boolean = true

  override fun isEnabledByDefault(): Boolean = true
}

internal suspend fun updateBazelFileTargetsWidget(project: Project) {
  if (!ApplicationManager.getApplication().isHeadlessEnvironment) {
    val statusBarWidgetsManager = project.serviceAsync<StatusBarWidgetsManager>()
    statusBarWidgetsManager.updateWidget(BazelFileTargetsWidgetFactory::class.java)
  }
}
