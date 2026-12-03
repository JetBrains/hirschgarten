package org.jetbrains.bazel.languages.starlark.utils

import com.intellij.psi.PsiElement
import com.intellij.psi.util.elementType
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.globbing.asGlobCallOrNull
import org.jetbrains.bazel.languages.starlark.parser.generated.StarlarkTokenTypes
import org.jetbrains.bazel.languages.starlark.psi.StarlarkBinaryExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkListLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.stringContents

/**
 * Heuristically checks if the given "srcs = ..." expression positively matches the source file
 */
@ApiStatus.Internal
fun srcsExpressionMatchPath(expr: PsiElement, relativePath: String): Boolean {
  if (expr is StarlarkCallExpression) {
    return expr.asGlobCallOrNull()?.matcher()?.match(relativePath) == true
  }

  if (expr is StarlarkStringLiteralExpression) {
    val value = expr.stringContents
    // TODO: support label refs
    if (value.contains(":") || value.startsWith("@") || value.startsWith("//"))
      return false
    return value == relativePath
  }

  if (expr is StarlarkListLiteralExpression) {
    return expr.getElements().any { srcsExpressionMatchPath(it, relativePath) }
  }

  if (expr is StarlarkBinaryExpression && expr.operator.elementType == StarlarkTokenTypes.PLUS) {
    return expr.expressionList.any { srcsExpressionMatchPath(it, relativePath) }
  }

  return false
}
