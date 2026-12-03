package org.jetbrains.bazel.languages.starlark.psi.ext

import com.intellij.psi.PsiElement
import com.intellij.psi.util.siblings
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.parser.generated.StarlarkTokenTypes
import org.jetbrains.bazel.languages.starlark.psi.StarlarkArgument
import org.jetbrains.bazel.languages.starlark.psi.StarlarkArgumentList
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.StarlarkKeywordArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkPositionalArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStatement

@get:ApiStatus.Internal
val StarlarkFile.topLevelCalls: Sequence<StarlarkCallExpression>
  get() = firstChild
    ?.siblings()
    .orEmpty()
    .filterIsInstance<StarlarkStatement>()
    .flatMap { it.firstChild?.siblings().orEmpty().filterIsInstance<StarlarkCallExpression>() }

@get:ApiStatus.Internal
val StarlarkReferenceExpression.callByCallee: StarlarkCallExpression?
  get() = parent as? StarlarkCallExpression

@get:ApiStatus.Internal
val StarlarkArgument.ownerCall: StarlarkCallExpression?
  get() = (parent as? StarlarkArgumentList)?.ownerCall

@get:ApiStatus.Internal
val StarlarkArgumentList.ownerCall: StarlarkCallExpression?
  get() = parent as? StarlarkCallExpression

@get:ApiStatus.Internal
val StarlarkCallExpression.calledFunctionName: String?
  get() = (callee as? StarlarkReferenceExpression)?.text

@ApiStatus.Internal
fun StarlarkExpression.keywordArgumentByValue(name: String): StarlarkKeywordArgumentExpression? =
  keywordArgumentByValue?.takeIf { it.name == name }

@get:ApiStatus.Internal
val StarlarkExpression.keywordArgumentByValue: StarlarkKeywordArgumentExpression?
  get() = parent as? StarlarkKeywordArgumentExpression

@get:ApiStatus.Internal
val StarlarkExpression.positionalArgumentByValue: StarlarkPositionalArgumentExpression?
  get() = parent as? StarlarkPositionalArgumentExpression

@get:ApiStatus.Internal
val StarlarkCallExpression.arguments: List<StarlarkArgument>
  get() = argumentList.arguments

@get:ApiStatus.Internal
val StarlarkCallExpression.keywordArguments: List<StarlarkKeywordArgumentExpression>
  get() = argumentList.keywordArguments

@get:ApiStatus.Internal
val StarlarkCallExpression.keywordArgumentNames: Set<String>
  get() = argumentList.keywordArgumentNames

@ApiStatus.Internal
fun StarlarkCallExpression.keywordArgument(name: String): StarlarkKeywordArgumentExpression? = argumentList.keywordArgument(name)

@get:ApiStatus.Internal
val StarlarkArgumentList.keywordArguments: List<StarlarkKeywordArgumentExpression>
  get() = arguments.filterIsInstance<StarlarkKeywordArgumentExpression>()

@get:ApiStatus.Internal
val StarlarkArgumentList.keywordArgumentNames: Set<String>
  get() = keywordArguments.mapNotNullTo(mutableSetOf()) { it.name }

@ApiStatus.Internal
fun StarlarkArgumentList.keywordArgument(name: String): StarlarkKeywordArgumentExpression? =
  keywordArguments.find { it.name == name }

@ApiStatus.Internal
fun StarlarkArgumentList.addFirstArgument(argument: PsiElement): PsiElement =
  addAfter(argument, node.findChildByType(StarlarkTokenTypes.LPAR)?.psi)

@ApiStatus.Internal
fun StarlarkArgumentList.addLastArgument(argument: PsiElement): PsiElement {
  val closing = node.findChildByType(StarlarkTokenTypes.RPAR)?.psi ?: return add(argument)
  return addBefore(argument, closing)
}
