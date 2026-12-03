package org.jetbrains.bazel.languages.starlark.inspection

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.languages.starlark.StarlarkFileType
import org.jetbrains.bazel.languages.starlark.psi.StarlarkAssignmentStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkComprehensionExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkDictCompExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElementVisitor
import org.jetbrains.bazel.languages.starlark.psi.StarlarkExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkForStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkListCompExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkSequenceExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.destructuringElements
import org.jetbrains.bazel.languages.starlark.psi.ext.forClauses
import org.jetbrains.bazel.languages.starlark.psi.ext.iterable
import org.jetbrains.bazel.languages.starlark.psi.ext.target
import org.jetbrains.bazel.languages.starlark.psi.ext.unwrapParentheses

@ApiStatus.Internal
class StarlarkAssignmentArityMismatchInspection : LocalInspectionTool() {
  override fun isAvailableForFile(file: PsiFile): Boolean = file.fileType is StarlarkFileType

  override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor = AssignmentArityMismatchVisitor(holder)

  private class AssignmentArityMismatchVisitor(private val holder: ProblemsHolder) : StarlarkElementVisitor() {
    override fun visitAssignmentStatement(node: StarlarkAssignmentStatement) {
      val left = node.leftHandSide
      val right = node.rightHandSide ?: return
      checkAssignmentArity(left, right)
    }

    override fun visitForStatement(node: StarlarkForStatement) {
      val target = node.target ?: return
      val iterable = node.iterable ?: return
      checkIterationTargetArity(target, iterable)
    }

    override fun visitListCompExpression(node: StarlarkListCompExpression) = checkComprehensionArity(node)

    override fun visitDictCompExpression(node: StarlarkDictCompExpression) = checkComprehensionArity(node)

    private fun checkComprehensionArity(node: StarlarkComprehensionExpression) {
      for (clause in node.forClauses) {
        val target = clause.target ?: continue
        val iterable = clause.iterable ?: continue
        checkIterationTargetArity(target, iterable)
      }
    }

    private fun checkIterationTargetArity(target: StarlarkExpression, iterable: StarlarkExpression) {
      val iteratedValues = iterable.destructuringElements ?: return

      for (iteratedValue in iteratedValues) {
        checkAssignmentArity(target, iteratedValue)
      }
    }

    private fun checkAssignmentArity(left: StarlarkExpression, right: StarlarkExpression): Boolean {
      val leftElements = (left.unwrapParentheses() as? StarlarkSequenceExpression)?.elements ?: return true
      val rightElements = right.destructuringElements ?: return true
      val leftArity = leftElements.size
      val rightArity = rightElements.size

      if (leftArity != rightArity) {
        holder.registerProblem(
          left,
          StarlarkBundle.message("inspection.description.assignment.arity.mismatch", leftArity, rightArity),
        )
        return false
      }

      var isValid = true
      for (index in leftElements.indices) {
        if (!checkAssignmentArity(leftElements[index], rightElements[index])) isValid = false
      }

      return isValid
    }
  }
}
