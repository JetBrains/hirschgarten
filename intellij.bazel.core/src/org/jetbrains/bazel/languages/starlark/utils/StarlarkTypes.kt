package org.jetbrains.bazel.languages.starlark.utils

import com.intellij.psi.util.parents
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.bazel.BazelGlobalFunctions
import org.jetbrains.bazel.languages.starlark.bazel.StarlarkTypeCheckFunctions
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkPositionalArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeAliasStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeAnnotation
import org.jetbrains.bazel.languages.starlark.psi.ext.arguments
import org.jetbrains.bazel.languages.starlark.psi.ext.ownerCall

/** True inside an annotation, inside the value of a type alias, and in the type argument of `cast(T, x)` or `isinstance(x, T)`. */
@ApiStatus.Internal
fun StarlarkElement.isInTypeExpression(): Boolean = parents(withSelf = false)
  .any { it is StarlarkTypeAnnotation || it is StarlarkTypeAliasStatement || it is StarlarkPositionalArgumentExpression && it.isTypeArgument() }

private fun StarlarkPositionalArgumentExpression.isTypeArgument(): Boolean {
  val call = ownerCall ?: return false
  val func = BazelGlobalFunctions.by(call) ?: return false
  val typeParamIndex = StarlarkTypeCheckFunctions.indexOfTypeParamOrNull(func) ?: return false
  return call.arguments.getOrNull(typeParamIndex) == this
}
