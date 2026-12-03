package org.jetbrains.bazel.languages.starlark.psi.ext

import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.psi.StarlarkExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkParenthesizedExpression

@ApiStatus.Internal
fun StarlarkExpression.unwrapParentheses(): StarlarkExpression {
  var current = this
  while (current is StarlarkParenthesizedExpression) {
    current = current.expression ?: return current
  }
  return current
}
