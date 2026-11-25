package org.jetbrains.bazel.languages.starlark.psi.statements

import com.intellij.lang.ASTNode
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.psi.StarlarkBaseElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElementVisitor
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeAnnotation

/** A declaration of a name with a type and without a value: `x: int`. Like an assignment, it binds the name. */
@ApiStatus.Internal
class StarlarkTypeDeclarationStatement(node: ASTNode) : StarlarkBaseElement(node), StarlarkBindingStatement {
  override fun acceptVisitor(visitor: StarlarkElementVisitor) = visitor.visitTypeDeclarationStatement(this)

  override fun getName(): String? = getBoundName()?.name ?: super.getName()

  override fun leftHandSide(): StarlarkBaseElement? = firstChild as? StarlarkBaseElement

  override fun getTypeAnnotation(): StarlarkTypeAnnotation? = findChildByClass(StarlarkTypeAnnotation::class.java)
}
