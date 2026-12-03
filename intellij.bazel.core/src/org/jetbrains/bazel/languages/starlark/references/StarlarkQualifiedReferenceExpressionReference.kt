package org.jetbrains.bazel.languages.starlark.references

import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiReferenceBase
import org.jetbrains.bazel.languages.starlark.psi.StarlarkArgumentList
import org.jetbrains.bazel.languages.starlark.psi.StarlarkAssignmentStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkKeywordArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.calledFunctionName
import org.jetbrains.bazel.languages.starlark.psi.ext.keywordArgument
import org.jetbrains.bazel.languages.starlark.psi.ext.identifier
import org.jetbrains.bazel.languages.starlark.psi.ext.qualifier

internal class StarlarkQualifiedReferenceExpressionReference (element: StarlarkReferenceExpression) :
  PsiReferenceBase<StarlarkReferenceExpression>(
    element,
    element.identifier?.textRangeInParent ?: TextRange(0, element.textLength),
    false,
  ) {

  override fun resolve(): PsiElement? {
    val identifier = element.name ?: return null
    val definition = element.getStructArgumentList()?.keywordArgument(identifier) ?: return null

    return (definition.expression as? StarlarkReferenceExpression)?.reference?.resolve() ?: definition
  }

  override fun getVariants(): Array<LookupElementBuilder> =
    element.getStructArgumentList()
      ?.arguments
      ?.mapNotNull { it.name }
      ?.map { LookupElementBuilder.create(it) }
      ?.toTypedArray()
    ?: emptyArray()
}

private fun StarlarkReferenceExpression.getStructArgumentList(): StarlarkArgumentList? {
  val qualifiedPartResolved = qualifier?.reference?.resolve() ?: return null
  val structCall = when (qualifiedPartResolved) {
    is StarlarkKeywordArgumentExpression -> qualifiedPartResolved.expression as? StarlarkCallExpression
    else -> (qualifiedPartResolved.parent as? StarlarkAssignmentStatement)?.rightHandSide as? StarlarkCallExpression
  } ?: return null
  if (structCall.calledFunctionName != "struct") return null
  return structCall.argumentList
}
