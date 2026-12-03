package org.jetbrains.bazel.languages.starlark.references

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkKeywordVariadicParameter
import org.jetbrains.bazel.languages.starlark.psi.StarlarkKeywordArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.parameters

internal class StarlarkKeywordArgumentReference(element: StarlarkKeywordArgumentExpression, range: TextRange) :
  StarlarkArgumentReference(element, range) {
  override fun resolve(): PsiElement? {
    val argumentName = element.name ?: return null
    val function = resolveFunction() ?: return null
    val parameters = function.parameters
    return parameters.find { it.name == argumentName } ?: parameters.find { it is StarlarkKeywordVariadicParameter }
  }
}
