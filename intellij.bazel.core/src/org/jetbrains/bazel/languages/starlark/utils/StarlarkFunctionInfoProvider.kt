package org.jetbrains.bazel.languages.starlark.utils

import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.bazel.BazelGlobalFunctions
import org.jetbrains.bazel.languages.starlark.bazel.Environment
import org.jetbrains.bazel.languages.starlark.bazel.isKwArgs
import org.jetbrains.bazel.languages.starlark.bazel.isVarArgs
import org.jetbrains.bazel.languages.starlark.globbing.asGlobCallOrNull
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallable
import org.jetbrains.bazel.languages.starlark.psi.StarlarkKeywordOnlyBoundary
import org.jetbrains.bazel.languages.starlark.psi.StarlarkKeywordVariadicParameter
import org.jetbrains.bazel.languages.starlark.psi.StarlarkMandatoryParameter
import org.jetbrains.bazel.languages.starlark.psi.StarlarkOptionalParameter
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkVariadicParameter
import org.jetbrains.bazel.languages.starlark.psi.ext.isTopLevel
import org.jetbrains.bazel.languages.starlark.psi.ext.signatureItems


@ApiStatus.Internal
interface StarlarkFunctionInfoProvider {
  fun resolve(call: StarlarkCallExpression): StarlarkFunctionInfo?
}

@ApiStatus.Internal
data class StarlarkFunctionInfo(
  val params: List<StarlarkFuncParam>,
  val allowedEnvironments: Set<Environment>? = null,
)

@ApiStatus.Internal
data class StarlarkFuncParam(
  val name: String,
  val positional: Boolean,
  val named: Boolean,
  val required: Boolean,
  val isVarArgs: Boolean,
  val isKwArgs: Boolean,
  /** Same as [org.jetbrains.bazel.languages.starlark.bazel.BazelGlobalFunctionParameter.aliases]. */
  val aliases: List<String> = emptyList(),
)

internal fun StarlarkFuncParam.hasNameOrAlias(name: String): Boolean = this.name == name || name in aliases

@ApiStatus.Internal
class StarlarkGlobalFunctionInfoProvider : StarlarkFunctionInfoProvider {
  override fun resolve(call: StarlarkCallExpression): StarlarkFunctionInfo? {
    if (!call.isTopLevel) return null
    if (call.resolvesToValidTarget()) return null

    val function = BazelGlobalFunctions.by(call = call, ignoreEnv = true) ?: return null
    val params = function.params.map {
      StarlarkFuncParam(it.name, it.positional, it.named, it.required, it.isVarArgs(), it.isKwArgs(), it.aliases)
    }
    val environment = function.environment.toSet()

    return StarlarkFunctionInfo(params, environment)
  }

  private fun StarlarkCallExpression.resolvesToValidTarget(): Boolean {
    // The callee of a glob call resolves to the matched files, not to a user function.
    if (asGlobCallOrNull() != null) return false
    val calledExpression = callee as? StarlarkReferenceExpression ?: return false
    val resolved = calledExpression.reference?.resolve()
    return resolved != null
  }
}

@ApiStatus.Internal
class StarlarkCallableFunctionInfoProvider : StarlarkFunctionInfoProvider {
  override fun resolve(call: StarlarkCallExpression): StarlarkFunctionInfo? {
    val callable = StarlarkCallableResolver.resolve(call) ?: return null
    return StarlarkFunctionInfo(getSignature(callable))
  }

  private fun getSignature(callable: StarlarkCallable): List<StarlarkFuncParam> {
    val signatureItems = callable.parameterList?.signatureItems.orEmpty()

    var keywordOnly = false
    val params = mutableListOf<StarlarkFuncParam>()

    for (item in signatureItems) {
      when (item) {
        is StarlarkKeywordOnlyBoundary -> {
          keywordOnly = true
        }
        is StarlarkVariadicParameter -> {
          val name = item.name ?: continue
          params.add(StarlarkFuncParam(name, positional = true, named = false, required = false, isVarArgs = true, isKwArgs = false))
          keywordOnly = true
        }
        is StarlarkKeywordVariadicParameter -> {
          val name = item.name ?: continue
          params.add(StarlarkFuncParam(name, positional = false, named = true, required = false, isVarArgs = false, isKwArgs = true))
        }
        is StarlarkMandatoryParameter -> {
          val name = item.name ?: continue
          params.add(StarlarkFuncParam(name, positional = !keywordOnly, named = true, required = true, isVarArgs = false, isKwArgs = false))
        }
        is StarlarkOptionalParameter -> {
          val name = item.name ?: continue
          params.add(StarlarkFuncParam(name, positional = !keywordOnly, named = true, required = false, isVarArgs = false, isKwArgs = false))
        }
      }
    }

    return params
  }
}
