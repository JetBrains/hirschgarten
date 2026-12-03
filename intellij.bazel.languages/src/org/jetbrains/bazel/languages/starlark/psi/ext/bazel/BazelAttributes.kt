package org.jetbrains.bazel.languages.starlark.psi.ext.bazel

import com.intellij.psi.util.isAncestor
import com.intellij.psi.util.parentOfType
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.psi.StarlarkArgument
import org.jetbrains.bazel.languages.starlark.psi.StarlarkDictLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkKeywordArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.calledFunctionName
import org.jetbrains.bazel.languages.starlark.psi.ext.ownerCall

/**
 * The rule attribute whose value holds this expression, as `srcs` for `"a"` in `srcs = ["a"] + glob(["*.h"])`.
 * A call ends the search, except the values of `select`, because Bazel resolves `select` to one of them.
 */
@get:ApiStatus.Internal
val StarlarkExpression.enclosingAttribute: StarlarkKeywordArgumentExpression?
  get() {
    val argument = parentOfType<StarlarkArgument>() ?: return null
    if (argument is StarlarkKeywordArgumentExpression) return argument
    val select = argument.ownerCall?.takeIf { it.calledFunctionName == "select" } ?: return null
    val conditions = argument.expression as? StarlarkDictLiteralExpression ?: return null
    if (conditions.keyValueExpressionList.none { it.value.isAncestor(this) }) return null
    return select.enclosingAttribute
  }
