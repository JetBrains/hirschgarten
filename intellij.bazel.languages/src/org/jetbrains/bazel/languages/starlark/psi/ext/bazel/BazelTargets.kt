package org.jetbrains.bazel.languages.starlark.psi.ext.bazel

import com.intellij.psi.PsiElement
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.bazel.BazelFileType
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkExpressionStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.ext.isTopLevel
import org.jetbrains.bazel.languages.starlark.psi.ext.keywordArgument
import org.jetbrains.bazel.languages.starlark.psi.ext.stringContents
import org.jetbrains.bazel.languages.starlark.psi.ext.topLevelCalls
import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.contract

/** True for a call with a string `name` argument that forms a whole top-level statement in a BUILD file. Such a call declares a Bazel target. */
@get:ApiStatus.Internal
val StarlarkCallExpression.isRuleTarget: Boolean
  get() = (parent as? StarlarkExpressionStatement)?.isTopLevel == true &&
          nameArgumentValue != null &&
          (containingFile as? StarlarkFile)?.isBuildFile == true

@OptIn(ExperimentalContracts::class)
@ApiStatus.Internal
fun PsiElement.isRuleTarget(): Boolean {
  contract { returns(true) implies (this@isRuleTarget is StarlarkCallExpression) }
  return this is StarlarkCallExpression && isRuleTarget
}

@get:ApiStatus.Internal
val StarlarkCallExpression.isBazelFileTopLevelCall: Boolean
  get() = isTopLevel && (containingFile as? StarlarkFile)?.bazelFileType.let { it == BazelFileType.BUILD || it == BazelFileType.MODULE }

@get:ApiStatus.Internal
val StarlarkCallExpression.nameArgumentValue: String?
  get() = keywordArgument("name")?.stringContents

@get:ApiStatus.Internal
val StarlarkCallExpression.ruleTargetName: String?
  get() = nameArgumentValue?.takeIf { isRuleTarget }

@get:ApiStatus.Internal
val StarlarkFile.bazelFileType: BazelFileType
  get() = BazelFileType.ofFileName(name)

@get:ApiStatus.Internal
val StarlarkFile.isBuildFile: Boolean
  get() = bazelFileType == BazelFileType.BUILD

@get:ApiStatus.Internal
val StarlarkFile.ruleTargets: Sequence<StarlarkCallExpression>
  get() = topLevelCalls.filter { it.isRuleTarget }

@ApiStatus.Internal
fun StarlarkFile.findRuleTarget(targetName: String): StarlarkCallExpression? {
  val file = this
  val rulesByName = CachedValuesManager.getCachedValue(file) {
    val rulesByName = HashMap<String, StarlarkCallExpression>()
    for (rule in file.ruleTargets) {
      val name = rule.nameArgumentValue ?: continue
      rulesByName.putIfAbsent(name, rule)
    }
    CachedValueProvider.Result.create(rulesByName, file)
  }
  return rulesByName[targetName]
}
