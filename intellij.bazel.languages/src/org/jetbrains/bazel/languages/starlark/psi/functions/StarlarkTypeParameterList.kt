package org.jetbrains.bazel.languages.starlark.psi.functions

import com.intellij.lang.ASTNode
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.psi.StarlarkBaseElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElementVisitor

/** The type parameters of a function or a type alias, as `[K, V]`. */
@ApiStatus.Internal
class StarlarkTypeParameterList(node: ASTNode) : StarlarkBaseElement(node) {
  override fun acceptVisitor(visitor: StarlarkElementVisitor) = visitor.visitTypeParameterList(this)

  fun getTypeParameters(): List<StarlarkTypeParameter> = findChildrenByClass(StarlarkTypeParameter::class.java).toList()
}
