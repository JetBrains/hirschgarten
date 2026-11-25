package org.jetbrains.bazel.languages.starlark.psi

import com.intellij.lang.ASTNode
import org.jetbrains.annotations.ApiStatus

/**
 * A type annotation: `: T` on a parameter or a variable, or `-> T` on a function.
 */
@ApiStatus.Internal
class StarlarkTypeAnnotation(node: ASTNode) : StarlarkBaseElement(node) {
  override fun acceptVisitor(visitor: StarlarkElementVisitor) = visitor.visitTypeAnnotation(this)

  fun getTypeExpression(): StarlarkBaseElement? = findChildByClass(StarlarkBaseElement::class.java)
}
