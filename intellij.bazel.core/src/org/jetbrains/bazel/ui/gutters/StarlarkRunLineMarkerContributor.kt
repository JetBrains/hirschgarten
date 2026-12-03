package org.jetbrains.bazel.ui.gutters

import com.intellij.execution.lineMarker.RunLineMarkerContributor
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.config.isBazelProject
import org.jetbrains.bazel.label.ResolvedLabel
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkListLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.allStringContents
import org.jetbrains.bazel.languages.starlark.psi.ext.bazel.ruleTargetName
import org.jetbrains.bazel.languages.starlark.psi.ext.callByCallee
import org.jetbrains.bazel.languages.starlark.psi.ext.calledFunctionName
import org.jetbrains.bazel.languages.starlark.psi.ext.keywordArgument
import org.jetbrains.bazel.languages.starlark.psi.ext.referenceByIdentifier
import org.jetbrains.bazel.languages.starlark.psi.ext.isTopLevel
import org.jetbrains.bazel.languages.starlark.psi.ext.stringContents
import org.jetbrains.bazel.languages.starlark.repomapping.calculateLabel
import org.jetbrains.bazel.runnerAction.BuildTargetAction
import org.jetbrains.bazel.sync.workspace.targetKind.TargetKindService
import org.jetbrains.bazel.target.getTargetInfo
import org.jetbrains.bazel.target.targetStorage
import org.jetbrains.bsp.protocol.BuildTargetInfo

@ApiStatus.Internal
open class StarlarkRunLineMarkerContributor : RunLineMarkerContributor() {
  override fun isDumbAware(): Boolean = true

  protected open fun isProjectApplicable(project: Project): Boolean =
    project.isBazelProject

  override fun getInfo(element: PsiElement): Info? {
    if (!isProjectApplicable(element.project)) return null
    val call = element.referenceByIdentifier?.callByCallee?.takeIf { it.isTopLevel } ?: return null
    return call.calculateMarkerInfo()
  }

  private fun StarlarkCallExpression.calculateMarkerInfo(): Info? {
    val virtualFile = containingFile.virtualFile ?: return null
    val ruleName = calledFunctionName ?: return null
    val targetName = ruleTargetName ?: return null
    val targetLabel = calculateLabel(project, virtualFile, targetName) ?: return null
    return calculateLineMarkerInfo(project, targetLabel, ruleName, tags()).takeIf { it.actions.isNotEmpty() }
  }

  private fun calculateLineMarkerInfo(
    project: Project,
    targetLabel: ResolvedLabel,
    ruleName: String,
    tags: List<String>?,
  ): Info {
    val actions = calculateEligibleActions(project, targetLabel, ruleName, tags).toTypedArray()
    val hasRunAction = actions.any { it !is BuildTargetAction }
    return Info(
      if (hasRunAction) AllIcons.Actions.Execute else AllIcons.Actions.Compile,
      actions,
    )
  }

  private fun calculateEligibleActions(
    project: Project,
    targetLabel: ResolvedLabel,
    ruleName: String,
    tags: List<String>?,
  ): List<AnAction> = buildList {
    val targetUtils = project.targetStorage
    val targetSummary = targetUtils.getTargetInfo(targetLabel)
    val targetKind = targetSummary?.kind ?: TargetKindService.getInstance().guessFromRuleName(ruleName)
    val tags = targetSummary?.tags ?: tags ?: emptyList()

    add(BuildTargetAction(targetLabel))

    if (targetKind.isExecutable) {
      val executableTarget =
        targetSummary ?: BuildTargetInfo(targetLabel, targetKind, tags)
      addAll(getExecutorActions(project, executableTarget))
    }
  }
}

private fun StarlarkCallExpression.tags(): List<String>? =
  (keywordArgument("tags")?.expression as? StarlarkListLiteralExpression)?.allStringContents
