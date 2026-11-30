package org.jetbrains.bazel.languages.starlark.inspection

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import com.intellij.psi.util.parentOfTypes
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.annotations.Nls
import org.jetbrains.bazel.commons.toVersionString
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.languages.starlark.StarlarkFileType
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElementVisitor
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeAnnotation
import org.jetbrains.bazel.languages.starlark.psi.expressions.StarlarkEllipsisExpression
import org.jetbrains.bazel.languages.starlark.psi.functions.StarlarkTypeParameterList
import org.jetbrains.bazel.languages.starlark.psi.statements.StarlarkTypeAliasStatement
import org.jetbrains.bazel.languages.starlark.types.StarlarkTypeSyntaxSupportStatus
import org.jetbrains.bazel.languages.starlark.types.isStarlarkTypeSyntaxEnabled

@ApiStatus.Internal
class StarlarkUnavailableTypeSyntaxInspection : LocalInspectionTool() {

  override fun isAvailableForFile(file: PsiFile): Boolean = file.fileType is StarlarkFileType
                                                            && !file.originalFile.isStarlarkTypeSyntaxEnabled(file.project)

  override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
    val file = holder.file.originalFile.virtualFile ?: return PsiElementVisitor.EMPTY_VISITOR
    val cause = StarlarkTypeSyntaxSupportStatus.of(file, holder.project).describeCause() ?: return PsiElementVisitor.EMPTY_VISITOR
    return UnavailableTypeSyntaxVisitor(holder, StarlarkBundle.message("inspection.description.type.syntax.not.available", cause))
  }
}

private class UnavailableTypeSyntaxVisitor(
  private val holder: ProblemsHolder,
  private val description: @Nls String,
) : StarlarkElementVisitor() {
  override fun visitTypeAnnotation(node: StarlarkTypeAnnotation) {
    holder.registerProblem(node, description)
  }

  override fun visitTypeAliasStatement(node: StarlarkTypeAliasStatement) {
    holder.registerProblem(node, description)
  }

  override fun visitTypeParameterList(node: StarlarkTypeParameterList) {
    if (node.parent !is StarlarkTypeAliasStatement) {
      holder.registerProblem(node, description)
    }
  }

  override fun visitEllipsisExpression(node: StarlarkEllipsisExpression) {
    if (!node.isInReportedTypeSyntax()) {
      holder.registerProblem(node, description)
    }
  }
}

private fun PsiElement.isInReportedTypeSyntax(): Boolean = parentOfTypes(StarlarkTypeAnnotation::class, StarlarkTypeAliasStatement::class) != null

private fun StarlarkTypeSyntaxSupportStatus.describeCause(): @Nls String? = when (this) {
  StarlarkTypeSyntaxSupportStatus.Enabled -> null
  StarlarkTypeSyntaxSupportStatus.NotBzlFile -> StarlarkBundle.message("inspection.description.type.syntax.not.available.cause.file")
  is StarlarkTypeSyntaxSupportStatus.UnsupportedRelease -> StarlarkBundle.message("inspection.description.type.syntax.not.available.cause.version", release.toVersionString())
  StarlarkTypeSyntaxSupportStatus.SyntaxFlagOff -> StarlarkBundle.message("inspection.description.type.syntax.not.available.cause.flag")
  StarlarkTypeSyntaxSupportStatus.PathNotAllowed -> StarlarkBundle.message("inspection.description.type.syntax.not.available.cause.path")
}
