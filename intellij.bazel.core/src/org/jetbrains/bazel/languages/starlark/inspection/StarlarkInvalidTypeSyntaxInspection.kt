package org.jetbrains.bazel.languages.starlark.inspection

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import com.intellij.psi.util.elementType
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.languages.starlark.StarlarkFileType
import org.jetbrains.bazel.languages.starlark.bazel.BazelGlobalFunction
import org.jetbrains.bazel.languages.starlark.bazel.BazelGlobalFunctions
import org.jetbrains.bazel.languages.starlark.bazel.StarlarkTypeCheckFunctions
import org.jetbrains.bazel.languages.starlark.parser.generated.StarlarkTokenTypes
import org.jetbrains.bazel.languages.starlark.psi.StarlarkPositionalArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkAssignmentStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkAugAssignmentStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkBindingSite
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElementVisitor
import org.jetbrains.bazel.languages.starlark.psi.StarlarkEllipsisExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeAliasStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeAnnotation
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeDeclarationStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeParameterList
import org.jetbrains.bazel.languages.starlark.psi.ext.arguments
import org.jetbrains.bazel.languages.starlark.psi.ext.callByCallee
import org.jetbrains.bazel.languages.starlark.psi.ext.isQualified
import org.jetbrains.bazel.languages.starlark.psi.ext.isTopLevel
import org.jetbrains.bazel.languages.starlark.psi.ext.referenceByIdentifier
import org.jetbrains.bazel.languages.starlark.psi.ext.unwrapParentheses
import org.jetbrains.bazel.languages.starlark.types.isStarlarkTypeCheckingEnabled
import org.jetbrains.bazel.languages.starlark.types.isStarlarkTypeSyntaxEnabled
import org.jetbrains.bazel.languages.starlark.utils.isInTypeExpression
import org.jetbrains.bazel.sync.workspace.snapshot.hasCommonSyncConfig
import org.jetbrains.bazel.sync.workspace.snapshot.safeWorkspaceSnapshotOrNull

@ApiStatus.Internal
class StarlarkInvalidTypeSyntaxInspection : LocalInspectionTool() {

  override fun isAvailableForFile(file: PsiFile): Boolean = file.fileType is StarlarkFileType
                                                            && file.originalFile.isStarlarkTypeSyntaxEnabled(file.project)

  override fun buildVisitor(
    holder: ProblemsHolder,
    isOnTheFly: Boolean
  ): PsiElementVisitor = InvalidTypeSyntaxVisitor(
    holder = holder,
    requiresAnnotationAtFirstBinding = holder.project.requiresTypeAnnotationAtFirstBinding(),
  )
}

private class InvalidTypeSyntaxVisitor(
  private val holder: ProblemsHolder,
  private val requiresAnnotationAtFirstBinding: Boolean,
) : StarlarkElementVisitor() {

  override fun visitElement(element: PsiElement) {
    if (element.isTypeCheckFunctionUsedAsName()) {
      holder.registerProblem(element, StarlarkBundle.message("inspection.description.reserved.type.check.function.name", element.text))
    }
  }

  override fun visitTypeAliasStatement(node: StarlarkTypeAliasStatement) {
    if (!node.isTopLevel) {
      val name = node.name ?: return
      holder.registerProblem(node, StarlarkBundle.message("inspection.description.type.alias.not.top.level", name))
    }
  }

  override fun visitEllipsisExpression(node: StarlarkEllipsisExpression) {
    if (!node.isInTypeExpression()) {
      holder.registerProblem(node, StarlarkBundle.message("inspection.description.ellipsis.expression.not.in.type"))
    }
  }

  override fun visitTypeParameterList(node: StarlarkTypeParameterList) {
    val names = mutableSetOf<String>()
    for (parameter in node.typeParameters) {
      val name = parameter.name ?: continue
      if (!names.add(name)) {
        holder.registerProblem(parameter, StarlarkBundle.message("inspection.description.type.parameter.duplicate", name))
      }
    }
  }

  override fun visitCallExpression(node: StarlarkCallExpression) {
    val function = BazelGlobalFunctions.by(node) ?: return
    if (function !in StarlarkTypeCheckFunctions.all) return
    if (!checkTwoPositionalArguments(node, function)) return
    // The Bazel parser accepts isinstance as it accepts cast, but the Bazel resolver rejects it.
    // No Bazel release supports it yet: https://github.com/bazelbuild/bazel/issues/27848.
    // When a release supports isinstance, gate this check on that release and on type checking.
    if (function == StarlarkTypeCheckFunctions.isinstance) {
      holder.registerProblem(node, StarlarkBundle.message("inspection.description.isinstance.not.supported"))
    }
  }

  /** The Bazel parser reads cast and isinstance as syntax, not as calls, so it accepts only two positional arguments. */
  private fun checkTwoPositionalArguments(node: StarlarkCallExpression, function: BazelGlobalFunction): Boolean {
    val arguments = node.arguments
    if (arguments.size == 2 && arguments.all { it is StarlarkPositionalArgumentExpression }) return true
    val (first, second) = function.params.map { it.name }
    holder.registerProblem(
      node,
      StarlarkBundle.message("inspection.description.type.check.function.arguments", function.name, first, second),
    )
    return false
  }

  override fun visitAugAssignmentStatement(node: StarlarkAugAssignmentStatement) {
    if (node.typeAnnotation != null) {
      holder.registerProblem(node, StarlarkBundle.message("inspection.description.aug.assignment.statement.must.not.have.type.annotation"))
    }
  }

  override fun visitTypeDeclarationStatement(node: StarlarkTypeDeclarationStatement) {
    checkTypedBindingLhs(node, node.typeAnnotation)
  }

  override fun visitAssignmentStatement(node: StarlarkAssignmentStatement) {
    checkTypedBindingLhs(node, node.typeAnnotation)
  }

  private fun checkTypedBindingLhs(node: StarlarkBindingSite, typeAnnotation: StarlarkTypeAnnotation?) {
    if (typeAnnotation == null) return
    val lhs = node.targets.singleOrNull() ?: return
    val target = lhs.unwrapParentheses()
    if (target !is StarlarkReferenceExpression || target.isQualified) {
      holder.registerProblem(lhs, StarlarkBundle.message("inspection.description.type.annotation.must.be.single.identifier"))
      return
    }
    if (requiresAnnotationAtFirstBinding) checkAnnotationAtFirstBinding(target)
  }

  private fun checkAnnotationAtFirstBinding(name: StarlarkReferenceExpression) {
    val text = name.name ?: return
    val firstBinding = name.reference?.resolve() ?: return
    if (firstBinding != name) {
      holder.registerProblem(name, StarlarkBundle.message("inspection.description.type.annotation.not.at.first.binding", text))
    }
  }
}

private fun PsiElement.isTypeCheckFunctionUsedAsName(): Boolean {
  if (elementType != StarlarkTokenTypes.IDENTIFIER || text !in StarlarkTypeCheckFunctions.allNames) return false
  val reference = referenceByIdentifier ?: return true
  return reference.isQualified || reference.callByCallee == null
}

/**
 * Bazel 9 always reports a type annotation after the first binding of a name.
 * Bazel 10 reports it only with static or dynamic type checking, because only then it runs the type tagger.
 */
private fun Project.requiresTypeAnnotationAtFirstBinding(): Boolean {
  val snapshot = safeWorkspaceSnapshotOrNull?.takeIf { it.hasCommonSyncConfig } ?: return true
  return snapshot.bazelInfo.release.major < 10 || isStarlarkTypeCheckingEnabled()
}
