package org.jetbrains.bazel.languages.starlark.inspection

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.languages.starlark.StarlarkFileType
import org.jetbrains.bazel.languages.starlark.psi.StarlarkAssignmentStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkAugAssignmentStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElementVisitor
import org.jetbrains.bazel.languages.starlark.psi.StarlarkForStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkParenthesizedExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkSequenceExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStarExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkSubscriptionExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.unwrapParentheses

@ApiStatus.Internal
class StarlarkInvalidAssignmentTargetInspection : LocalInspectionTool() {
  override fun isAvailableForFile(file: PsiFile): Boolean = file.fileType is StarlarkFileType

  override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor = InvalidAssignmentTargetVisitor(holder)

  private class InvalidAssignmentTargetVisitor(private val holder: ProblemsHolder) : StarlarkElementVisitor() {
    override fun visitAssignmentStatement(node: StarlarkAssignmentStatement) {
      searchForInvalidTargetAndReport(node.leftHandSide)
    }

    override fun visitAugAssignmentStatement(node: StarlarkAugAssignmentStatement) {
      val lhs = node.leftHandSide
      val target = lhs.unwrapParentheses()
      if (target is StarlarkSequenceExpression) {
        holder.registerProblem(lhs, StarlarkBundle.message("inspection.description.assignment.target.augmented.sequence"))
        return
      }
      searchForInvalidTargetAndReport(lhs)
    }

    override fun visitForStatement(node: StarlarkForStatement) {
      node.targets.forEach(::searchForInvalidTargetAndReport)
    }

    private fun searchForInvalidTargetAndReport(target: PsiElement) {
      val invalid = firstInvalidTarget(target) ?: return
      holder.registerProblem(
        invalid,
        StarlarkBundle.message("inspection.description.assignment.target.invalid", invalid.text),
      )
    }

    private fun firstInvalidTarget(target: PsiElement): PsiElement? =
      when (target) {
        is StarlarkSubscriptionExpression,
        is StarlarkReferenceExpression -> null
        is StarlarkParenthesizedExpression -> {
          val inner = target.unwrapParentheses()
          if (inner != target) firstInvalidTarget(inner) else target
        }

        is StarlarkSequenceExpression -> target.elements.firstNotNullOfOrNull(::firstInvalidElement)

        else -> target
      }

    /**
     * A starred target is valid only as an element of a tuple or a list, so only its operand is checked here.
     * StarlarkUnsupportedPythonSyntaxInspection reports the '*'.
     */
    private fun firstInvalidElement(element: PsiElement): PsiElement? =
      if (element is StarlarkStarExpression) element.expression?.let(::firstInvalidTarget)
      else firstInvalidTarget(element)
  }
}
