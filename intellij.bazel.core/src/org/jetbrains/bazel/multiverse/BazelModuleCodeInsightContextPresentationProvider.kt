package org.jetbrains.bazel.multiverse

import com.intellij.codeInsight.multiverse.CodeInsightContext
import com.intellij.codeInsight.multiverse.CodeInsightContextPresentationProvider
import com.intellij.codeInsight.multiverse.ModuleContext
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.NlsSafe
import com.intellij.workspaceModel.ide.legacyBridge.findModuleEntity
import org.jetbrains.annotations.Nls
import org.jetbrains.bazel.assets.BazelPluginIcons
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import org.jetbrains.bazel.sync.workspace.snapshot.configurationPresentableNames
import org.jetbrains.bazel.sync.workspace.snapshot.targetPresentableText
import org.jetbrains.bazel.target.TargetStorage
import org.jetbrains.bazel.target.targetStorage
import org.jetbrains.bazel.workspacemodel.entities.bazelModuleExtension
import org.jetbrains.bazel.workspacemodel.entities.targetKey
import javax.swing.Icon

internal class BazelModuleCodeInsightContextPresentationProvider : CodeInsightContextPresentationProvider<ModuleContext> {
  override fun isApplicable(context: CodeInsightContext): Boolean =
    context is ModuleContext && context.getModule()?.findModuleEntity()?.bazelModuleExtension != null

  override fun getIcon(
    context: ModuleContext,
    project: Project,
  ): Icon = BazelPluginIcons.bazel

  override fun getPresentableText(
    context: ModuleContext,
    project: Project,
  ): @Nls String {
    val module = context.getModule()?.findModuleEntity() ?: return ""
    val bazelEntity = module.bazelModuleExtension ?: return ""
    val targetKey = bazelEntity.targetKey
    @NlsSafe val text = targetPresentableText(targetKey.label.toString(), configurationName(project.targetStorage, targetKey))
    return text
  }

  /** Returns the configuration name of [key] only when the label of [key] has two or more configurations. */
  private fun configurationName(targetStorage: TargetStorage, key: WorkspaceTargetKey): String? {
    val ids = targetStorage.getConfigurationIds(key.label)
    if (ids.size < 2 || key.configuration !in ids) return null
    return configurationPresentableNames(ids, targetStorage::getConfiguration)[ids.indexOf(key.configuration)]
  }
}
