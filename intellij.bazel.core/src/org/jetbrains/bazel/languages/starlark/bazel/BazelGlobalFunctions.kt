package org.jetbrains.bazel.languages.starlark.bazel

import com.intellij.openapi.extensions.ExtensionPointName
import com.intellij.openapi.externalSystem.autolink.mapExtensionSafe
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.ext.bazel.bazelFileType
import org.jetbrains.bazel.languages.starlark.psi.ext.calledFunctionName
import org.jetbrains.bazel.languages.starlark.types.isStarlarkTypeSyntaxEnabled

@ApiStatus.Internal
enum class Environment {
  BZL,
  BUILD,
  MODULE,
  REPO,
  VENDOR,
  ;

  companion object {
    fun from(psi: PsiElement): Environment? {
      val file = psi.containingFile as? StarlarkFile ?: return null
      return when (file.bazelFileType) {
        BazelFileType.BUILD -> BUILD
        BazelFileType.EXTENSION -> BZL
        BazelFileType.MODULE, BazelFileType.WORKSPACE -> MODULE
        BazelFileType.REPO -> REPO
        BazelFileType.VENDOR -> VENDOR
      }
    }
  }
}

@ApiStatus.Internal
data class BazelGlobalFunctionParameter(
  val name: String,
  val doc: String?,
  val defaultValue: String?,
  val named: Boolean,
  val positional: Boolean,
  val required: Boolean,
  /**
   * Other names that a call can use for this parameter.
   * The signature generators set the aliases from `RuleParamAliases`.
   */
  val aliases: List<String>,
)

internal fun BazelGlobalFunctionParameter.isKwArgs() = name.startsWith("**")

internal fun BazelGlobalFunctionParameter.isVarArgs() = name.startsWith("*")

internal fun BazelGlobalFunctionParameter.hasNameOrAlias(name: String): Boolean = this.name == name || name in aliases

@ApiStatus.Internal
data class BazelGlobalFunction(
  val name: String,
  val doc: String?,
  val environment: List<Environment>,
  val params: List<BazelGlobalFunctionParameter>,
  val returnType: String? = null,
)

@ApiStatus.Internal
interface StarlarkGlobalFunctionProvider {

  fun functions(project: Project): List<BazelGlobalFunction>

  fun functions(project: Project, name: String): List<BazelGlobalFunction> = functions(project).filter { it.name == name }

  companion object {
    val extensionPoint = ExtensionPointName<StarlarkGlobalFunctionProvider>("org.jetbrains.bazel.starlarkGlobalFunctionProvider")
  }
}

@ApiStatus.Internal
class BazelGlobalFunctions {
  companion object {
    // These properties read from the extension point dynamically to support test isolation.
    // Extension points can be masked/replaced during tests, so caching the initial value
    // would cause subsequent tests to see stale data.
    fun all(at: PsiElement): Map<String, BazelGlobalFunction> =
      StarlarkGlobalFunctionProvider.extensionPoint
        .mapExtensionSafe { it.functions(at.project) }
        .flatten()
        .filterAvailableAt(at)
        .associateBy { it.name }

    /** With [ignoreEnv], it returns a function of another environment when the file environment has no function with [name]. */
    fun by(name: String, at: PsiElement, ignoreEnv: Boolean = false): BazelGlobalFunction? {
      val functions = StarlarkGlobalFunctionProvider.extensionPoint
        .mapExtensionSafe { it.functions(at.project, name) }
        .flatten()
      val available = functions.filterAvailableAt(at).firstOrNull()
      if (available != null || !ignoreEnv) return available
      return functions.filterAvailableAt(at, ignoreEnv = true).firstOrNull()
    }

    fun by(
      call: StarlarkCallExpression,
      ignoreEnv: Boolean = false,
    ): BazelGlobalFunction? = call.calledFunctionName
      ?.let { by(it, call, ignoreEnv) }
  }
}

private fun List<BazelGlobalFunction>.filterAvailableAt(at: PsiElement, ignoreEnv: Boolean = false): List<BazelGlobalFunction> {
  val environment = Environment.from(at)
  return filter {
    it.isMatchingEnv(environment, ignoreEnv) && it.isAllowedTypeCheckFunction(at)
  }
}

private fun BazelGlobalFunction.isMatchingEnv(environment: Environment?, ignoreEnv: Boolean): Boolean {
  return ignoreEnv || environment != null && environment in this.environment
}

private fun BazelGlobalFunction.isAllowedTypeCheckFunction(at: PsiElement): Boolean {
  return this !in StarlarkTypeCheckFunctions.all || at.containingFile.isStarlarkTypeSyntaxEnabled(at.project)
}
