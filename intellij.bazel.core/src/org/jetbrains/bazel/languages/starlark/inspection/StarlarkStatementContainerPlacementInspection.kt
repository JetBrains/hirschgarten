package org.jetbrains.bazel.languages.starlark.inspection

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.annotations.Nls
import org.jetbrains.bazel.commons.constants.Constants
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.languages.starlark.StarlarkFileType
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCompoundStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElementVisitor
import org.jetbrains.bazel.languages.starlark.psi.StarlarkForStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkIfStatement
import org.jetbrains.bazel.languages.starlark.psi.ext.isTopLevel


@ApiStatus.Internal
class StarlarkStatementContainerPlacementInspection : LocalInspectionTool() {
  override fun isAvailableForFile(file: PsiFile): Boolean = file.fileType is StarlarkFileType

  override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor = StatementContainerVisitor(holder)

  class StatementContainerVisitor(private val holder: ProblemsHolder) : StarlarkElementVisitor() {
    override fun visitForStatement(node: StarlarkForStatement) {
      if (!node.isTopLevel) return
      reportTopLevel(
        node,
        inBuildFile = StarlarkBundle.message("inspection.description.for.placement.build"),
        inWorkspaceFile = StarlarkBundle.message("inspection.description.for.placement.workspace"),
        elsewhere = StarlarkBundle.message("inspection.description.for.placement"),
      )
    }

    override fun visitIfStatement(node: StarlarkIfStatement) {
      if (!node.isTopLevel) return
      reportTopLevel(
        node,
        inBuildFile = StarlarkBundle.message("inspection.description.if.placement.build"),
        inWorkspaceFile = StarlarkBundle.message("inspection.description.if.placement.workspace"),
        elsewhere = StarlarkBundle.message("inspection.description.if.placement"),
      )
    }

    private fun reportTopLevel(
      node: StarlarkCompoundStatement,
      @Nls inBuildFile: String,
      @Nls inWorkspaceFile: String,
      @Nls elsewhere: String,
    ) {
      val description = when (holder.file.name) {
        in Constants.BUILD_FILE_NAMES -> inBuildFile
        in WORKSPACE_ONLY_FILE_NAMES -> inWorkspaceFile
        else -> elsewhere
      }
      holder.registerProblem(node, description)
    }
  }

  companion object {
    private val WORKSPACE_ONLY_FILE_NAMES = arrayOf(Constants.WORKSPACE_FILE_NAME, "WORKSPACE.bazel", "WORKSPACE.bzlmod")
  }
}
