package org.jetbrains.bazel.languages.starlark.inspection

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.util.elementType
import com.intellij.psi.util.siblings
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.languages.starlark.StarlarkFileType
import org.jetbrains.bazel.languages.starlark.elements.StarlarkTokenSets
import org.jetbrains.bazel.languages.starlark.parser.generated.StarlarkTokenTypes
import org.jetbrains.bazel.languages.starlark.psi.StarlarkBinaryExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkDoubleStarExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElementVisitor
import org.jetbrains.bazel.languages.starlark.psi.StarlarkExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkGeneratorExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStarExpression

@ApiStatus.Internal
class StarlarkUnsupportedPythonSyntaxInspection : LocalInspectionTool() {
  override fun isAvailableForFile(file: PsiFile): Boolean = file.fileType is StarlarkFileType

  override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor = UnsupportedSyntaxVisitor(holder)

  private class UnsupportedSyntaxVisitor(private val holder: ProblemsHolder) : StarlarkElementVisitor() {
    override fun visitElement(element: PsiElement) {
      if (StarlarkTokenSets.RESERVED_KEYWORDS.contains(element.elementType))
        holder.registerProblem(
          element,
          StarlarkBundle.message("inspection.description.unsupported.keyword", element.text),
        )
    }

    override fun visitGeneratorExpression(node: StarlarkGeneratorExpression) {
      holder.registerProblem(
        node,
        StarlarkBundle.message("inspection.description.unsupported.generator.expression"),
      )
    }

    override fun visitStarExpression(node: StarlarkStarExpression) {
      holder.registerProblem(
        node,
        StarlarkBundle.message("inspection.description.unsupported.unpacking.expression"),
      )
    }

    override fun visitDoubleStarExpression(node: StarlarkDoubleStarExpression) {
      holder.registerProblem(
        node,
        StarlarkBundle.message("inspection.description.unsupported.unpacking.expression"),
      )
    }

    override fun visitBinaryExpression(node: StarlarkBinaryExpression) {
      val operator = node.operator
      when {
        operator.elementType == StarlarkTokenTypes.EXP ->
          holder.registerProblem(
            operator,
            StarlarkBundle.message("inspection.description.unsupported.binary.operator", operator.text),
          )
        StarlarkTokenSets.COMPARISON_OPERATIONS.contains(operator.elementType) && node.isPartOfChainedComparison() ->
          holder.registerProblem(
            node,
            node.operatorProblemRange(),
            StarlarkBundle.message("inspection.description.unsupported.chained.comparison"),
          )
      }
    }

    private fun StarlarkBinaryExpression.isPartOfChainedComparison(): Boolean =
      left.isComparisonExpression() || right.isComparisonExpression()

    private fun StarlarkExpression?.isComparisonExpression(): Boolean {
      val binaryExpression = this as? StarlarkBinaryExpression ?: return false
      return StarlarkTokenSets.COMPARISON_OPERATIONS.contains(binaryExpression.operator.elementType)
    }

    private fun StarlarkBinaryExpression.operatorProblemRange(): TextRange {
      val endElement = when (operator.elementType) {
        StarlarkTokenTypes.NOT_KEYWORD -> operator.nextNonTrivialSibling()?.takeIf { it.elementType == StarlarkTokenTypes.IN_KEYWORD } ?: operator
        else -> operator
      }
      return TextRange(operator.textRange.startOffset - textRange.startOffset, endElement.textRange.endOffset - textRange.startOffset)
    }

    private fun PsiElement.nextNonTrivialSibling(): PsiElement? =
      siblings(withSelf = false).firstOrNull { it !is PsiWhiteSpace && it !is PsiComment && it !is PsiErrorElement }
  }
}
