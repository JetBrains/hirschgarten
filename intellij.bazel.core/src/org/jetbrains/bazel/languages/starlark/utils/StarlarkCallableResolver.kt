package org.jetbrains.bazel.languages.starlark.utils

import com.intellij.psi.PsiElement
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.globbing.asGlobCallOrNull
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallable
import org.jetbrains.bazel.languages.starlark.psi.StarlarkLambdaExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkNamedLoadValue
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.assignedValue
import org.jetbrains.bazel.languages.starlark.psi.ext.unwrapParentheses


@ApiStatus.Internal
object StarlarkCallableResolver {
  fun resolve(call: StarlarkCallExpression): StarlarkCallable? {
    // The callee of a glob call resolves to the matched files, not to a callable.
    if (call.asGlobCallOrNull() != null) return null
    val callee = call.callee.unwrapParentheses()
    if (callee is StarlarkLambdaExpression) return callee

    val refExpr = callee as? StarlarkReferenceExpression ?: return null
    val resolved = refExpr.reference?.resolve() ?: return null

    return getCallableFromResolvedReference(resolved)
  }

  private fun getCallableFromResolvedReference(resolved: PsiElement): StarlarkCallable? =
    when (resolved) {
      is StarlarkCallable -> resolved
      is StarlarkReferenceExpression -> resolveLambdaAlias(resolved)
      is StarlarkNamedLoadValue -> resolveLoadedCallable(resolved)
      else -> null
    }

  private fun resolveLambdaAlias(target: StarlarkReferenceExpression): StarlarkCallable? {
    return target.assignedValue as? StarlarkLambdaExpression
  }

  private fun resolveLoadedCallable(loadValue: StarlarkNamedLoadValue): StarlarkCallable? {
    val loaded = loadValue.stringLiteralExpression ?: return null
    return loaded.reference?.resolve() as? StarlarkCallable
  }
}
