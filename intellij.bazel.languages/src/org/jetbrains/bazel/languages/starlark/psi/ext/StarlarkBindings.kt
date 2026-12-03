package org.jetbrains.bazel.languages.starlark.psi.ext

import com.intellij.psi.PsiElement
import com.intellij.psi.tree.IElementType
import com.intellij.psi.util.elementType
import com.intellij.psi.util.parentOfType
import com.intellij.psi.util.parents
import com.intellij.psi.util.siblings
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.parser.generated.StarlarkTokenTypes
import org.jetbrains.bazel.languages.starlark.psi.StarlarkAssignmentStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkBindingSite
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallable
import org.jetbrains.bazel.languages.starlark.psi.StarlarkComprehensionExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkDictLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.StarlarkForStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFunctionDeclaration
import org.jetbrains.bazel.languages.starlark.psi.StarlarkIfStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkListLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkParameterList
import org.jetbrains.bazel.languages.starlark.psi.StarlarkParenthesizedExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkSequenceExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStarExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStatementList
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTupleExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeAliasStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeAnnotation
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeDeclarationStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeParameter

/**
 * The bindings that this element sees, in its own scope and in the scopes around it.
 * A binding comes before the bindings that it shadows.
 *
 * https://github.com/bazelbuild/starlark/blob/6dd78ee3a66820a8b7571239946466cc702b209e/spec.md#name-binding-and-variables
 */
@get:ApiStatus.Internal
val StarlarkElement.visibleBindings: Sequence<StarlarkElement>
  get() = sequence {
    val element = this@visibleBindings
    yieldAll(element.visibleTypeParameters())
    var current: PsiElement? = element
    while (current != null) {
      val scopeRoot = findScopeRoot(current) ?: break
      yieldBindingsInScope(scopeRoot, element, isScopeRoot = true)
      current = scopeRoot.parent
    }
  }

@get:ApiStatus.Internal
val StarlarkReferenceExpression.bindingSite: StarlarkBindingSite?
  get() {
    if (!isBindableName()) return null
    val target = parents(withSelf = true).first { it.parent?.isTargetPart() != true }
    val site = target.parent as? StarlarkBindingSite ?: return null
    return site.takeIf { target in it.targets }
  }

@get:ApiStatus.Internal
val StarlarkReferenceExpression.isBinding: Boolean
  get() = bindingSite != null

@get:ApiStatus.Internal
val StarlarkBindingSite.boundNames: List<StarlarkReferenceExpression>
  get() = targets.flatMap { it.namesInTarget() }

@ApiStatus.Internal
data class StarlarkForClause(val target: StarlarkExpression?, val iterable: StarlarkExpression?)

@get:ApiStatus.Internal
val StarlarkComprehensionExpression.forClauses: Sequence<StarlarkForClause>
  get() = findForClauses()

@get:ApiStatus.Internal
val StarlarkForStatement.target: StarlarkExpression?
  get() = findForClauses().singleOrNull()?.target

@get:ApiStatus.Internal
val StarlarkForStatement.iterable: StarlarkExpression?
  get() = findForClauses().singleOrNull()?.iterable

/**
 * The part of the right side that an assignment gives this name. For `a` in `a, b = 1, 2`, it is `1`.
 * Null when the two sides do not match.
 */
@get:ApiStatus.Internal
val StarlarkReferenceExpression.assignedValue: StarlarkExpression?
  get() {
    val assignment = parentOfType<StarlarkAssignmentStatement>() ?: return null
    val lhs = assignment.leftHandSide
    val rhs = assignment.rightHandSide ?: return null
    return matchAssignedValue(lhs, rhs, this)
  }

/**
 * The values that destructuring this expression gives: the elements of a tuple or a list, or the keys of a dict.
 * Another literal gives itself as one value. Null when the values are not known, as for a call or a dict with `**`.
 */
@get:ApiStatus.Internal
val StarlarkExpression.destructuringElements: List<StarlarkExpression>?
  get() = when (val value = unwrapParentheses()) {
    is StarlarkSequenceExpression -> value.elements
    is StarlarkDictLiteralExpression -> if (value.doubleStarExpressionList.isEmpty()) value.keyValueExpressionList.map { it.key } else null
    is StarlarkLiteralExpression -> listOf(value)
    else -> null
  }

private fun PsiElement.namesInTarget(): List<StarlarkReferenceExpression> =
  when {
    this is StarlarkReferenceExpression -> listOfNotNull(takeIf { it.isBindableName() })
    isTargetPart() -> children.flatMap { it.namesInTarget() }
    else -> emptyList()
  }

private fun StarlarkReferenceExpression.isBindableName(): Boolean = !isQualified && name != "_"

private fun PsiElement.findForClauses(): Sequence<StarlarkForClause> =
  childTokens(StarlarkTokenTypes.FOR_KEYWORD).map { forKeyword ->
    val inKeyword = forKeyword.nextUntil(StarlarkTokenTypes.FOR_KEYWORD).firstOrNull { it.elementType === StarlarkTokenTypes.IN_KEYWORD }
    StarlarkForClause(
      target = forKeyword.nextUntil(StarlarkTokenTypes.IN_KEYWORD).firstNotNullOfOrNull { it as? StarlarkExpression },
      iterable = inKeyword?.nextUntil(StarlarkTokenTypes.FOR_KEYWORD)?.firstNotNullOfOrNull { it as? StarlarkExpression },
    )
  }

private fun PsiElement.childTokens(type: IElementType): Sequence<PsiElement> =
  firstChild?.siblings().orEmpty().filter { it.elementType === type }

private fun PsiElement.nextUntil(stop: IElementType): Sequence<PsiElement> =
  siblings(withSelf = false).takeWhile { it.elementType !== stop }

private fun PsiElement.isTargetPart(): Boolean =
  this is StarlarkParenthesizedExpression ||
  this is StarlarkTupleExpression ||
  this is StarlarkListLiteralExpression ||
  this is StarlarkStarExpression

private tailrec fun findScopeRoot(element: PsiElement): PsiElement? =
  when (element) {
    is StarlarkFile, is StarlarkCallable -> element
    // Default values, parameter types and the return type refer to the scope around the callable, not the callable scope.
    is StarlarkParameterList -> element.ownerCallable?.parent?.let(::findScopeRoot)
    is StarlarkTypeAnnotation if element.ownerCallable != null -> element.ownerCallable?.parent?.let(::findScopeRoot)
    else ->
      when (val parent = element.parent) {
        null -> null
        is StarlarkForStatement -> {
          // For-loop is scope root only when coming from its body (statement list)
          if (element is StarlarkStatementList) parent else findScopeRoot(parent)
        }
        is StarlarkComprehensionExpression -> {
          // In a comprehension, the first 'for' resolves using the scope that contains the
          // comprehension, while all later 'for's resolve within the comprehension's scope.
          val firstClause = parent.forClauses.firstOrNull()
          if (element == firstClause?.target || element == firstClause?.iterable) findScopeRoot(parent) else parent
        }

        else -> findScopeRoot(parent)
      }
  }

private suspend fun SequenceScope<StarlarkElement>.yieldBindingsInScope(
  scopeRoot: PsiElement,
  element: PsiElement,
  isScopeRoot: Boolean = false,
) {
  when (scopeRoot) {
    is StarlarkFile -> {
      yieldAll(scopeRoot.topLevelLoads.flatMap { it.loadValues })
      for (child in scopeRoot.children) yieldBindingsInScope(child, element)
    }
    is StarlarkCallable ->
      if (isScopeRoot) {
        yieldAll(scopeRoot.parameters)
        if (scopeRoot is StarlarkFunctionDeclaration) {
          scopeRoot.statementList?.let { yieldBindingsInScope(it, element) }
          yieldAll(scopeRoot.typeParameters)
        }
      } else if (scopeRoot is StarlarkFunctionDeclaration) {
        yield(scopeRoot)
      }
    is StarlarkIfStatement -> for (statements in scopeRoot.statementListList) yieldBindingsInScope(statements, element)
    is StarlarkForStatement -> {
      scopeRoot.statementList?.let { yieldBindingsInScope(it, element) }
      // Add loop variables only if this is the scope root (searching from inside
      // this for-loop) or if element is textually after this for-loop
      if (isScopeRoot || element.textOffset > scopeRoot.textRange.endOffset) yieldAll(scopeRoot.boundNames)
    }
    is StarlarkComprehensionExpression -> yieldAll(scopeRoot.boundNames)
    is StarlarkStatementList -> for (child in scopeRoot.statements) yieldBindingsInScope(child, element)
    is StarlarkAssignmentStatement, is StarlarkTypeDeclarationStatement -> yieldAll(scopeRoot.boundNames)
    is StarlarkTypeAliasStatement -> yield(scopeRoot)
  }
}

/**
 * The type parameters that [this] element sees.
 * An annotation of a parameter or of the return type sees the type parameters of its function.
 * The value of an alias sees the type parameters of the alias.
 */
private fun StarlarkElement.visibleTypeParameters(): List<StarlarkTypeParameter> {
  val annotation = parentOfType<StarlarkTypeAnnotation>(withSelf = true)
  val owner = annotation?.ownerCallable as? StarlarkFunctionDeclaration ?: parentOfType<StarlarkTypeAliasStatement>()
  return owner?.typeParameters.orEmpty()
}

private fun matchAssignedValue(lhs: StarlarkExpression, rhs: StarlarkExpression, target: StarlarkReferenceExpression): StarlarkExpression? {
  if (lhs == target) return rhs

  val lhsElements = (lhs.unwrapParentheses() as? StarlarkSequenceExpression)?.elements ?: return null
  val rhsElements = rhs.destructuringElements ?: return null
  if (lhsElements.size != rhsElements.size) return null

  for ((lhsElement, rhsElement) in lhsElements.zip(rhsElements)) {
    matchAssignedValue(lhsElement, rhsElement, target)?.let { return it }
  }

  return null
}

