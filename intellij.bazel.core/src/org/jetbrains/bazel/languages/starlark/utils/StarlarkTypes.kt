package org.jetbrains.bazel.languages.starlark.utils

import com.intellij.psi.PsiElement
import com.intellij.psi.util.parents
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.bazel.BazelGlobalFunctions
import org.jetbrains.bazel.languages.starlark.bazel.StarlarkTypeCheckFunctions
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeAnnotation
import org.jetbrains.bazel.languages.starlark.psi.expressions.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.expressions.arguments.StarlarkArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.functions.StarlarkTypeParameter
import org.jetbrains.bazel.languages.starlark.psi.statements.StarlarkTypeAliasStatement

/** A type alias or a type parameter. Without type checking, Bazel binds neither of them as a value. */
@ApiStatus.Internal
fun PsiElement.isTypeOnlyName(): Boolean = this is StarlarkTypeAliasStatement || this is StarlarkTypeParameter

/** A name that is not type-only. With [includeTypeAliases], a type alias also counts. */
@ApiStatus.Internal
fun PsiElement.isValueName(includeTypeAliases: Boolean): Boolean = !isTypeOnlyName() || includeTypeAliases && this is StarlarkTypeAliasStatement

/** True inside an annotation, inside the value of a type alias, and in the type argument of `cast(T, x)` or `isinstance(x, T)`. */
@ApiStatus.Internal
fun PsiElement.isInTypeExpression(): Boolean = parents(withSelf = false)
  .any { it is StarlarkTypeAnnotation || it is StarlarkTypeAliasStatement || it.isTypeArgument() }

private fun PsiElement.isTypeArgument(): Boolean {
  if (this !is StarlarkArgumentExpression) return false
  val call = parent?.parent as? StarlarkCallExpression ?: return false
  val func = BazelGlobalFunctions.by(call) ?: return false
  val typeParamIndex = StarlarkTypeCheckFunctions.indexOfTypeParamOrNull(func) ?: return false
  return call.getArgumentList()?.getArguments()?.getOrNull(typeParamIndex) == this
}
