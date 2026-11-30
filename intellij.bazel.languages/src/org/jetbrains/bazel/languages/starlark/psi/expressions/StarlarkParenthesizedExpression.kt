package org.jetbrains.bazel.languages.starlark.psi.expressions

import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.elements.StarlarkTokenSets
import org.jetbrains.bazel.languages.starlark.psi.StarlarkBaseElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElementVisitor

@ApiStatus.Internal
class StarlarkParenthesizedExpression(node: ASTNode) : StarlarkBaseElement(node) {
  override fun acceptVisitor(visitor: StarlarkElementVisitor) = visitor.visitParenthesizedExpression(this)

  fun getTuple(): StarlarkTupleExpression? = findChildByClass(StarlarkTupleExpression::class.java)

  fun getExpression(): PsiElement? = findChildrenByType<PsiElement>(StarlarkTokenSets.EXPRESSIONS).singleOrNull()
}

/** Returns the expression inside all parentheses around this element, or this element. */
@ApiStatus.Internal
fun PsiElement.unwrapParentheses(): PsiElement {
  var current = this
  while (current is StarlarkParenthesizedExpression) {
    current = current.getExpression() ?: return current
  }
  return current
}
