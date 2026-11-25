package org.jetbrains.bazel.languages.starlark.psi.functions

import com.intellij.lang.ASTNode
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.SearchScope
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElementVisitor
import org.jetbrains.bazel.languages.starlark.psi.StarlarkNamedElement

/** A type parameter, as `T` in `def f[T](x: T)` or in `type Pair[T] = tuple[T, T]`. */
@ApiStatus.Internal
class StarlarkTypeParameter(node: ASTNode) : StarlarkNamedElement(node) {
  override fun acceptVisitor(visitor: StarlarkElementVisitor) = visitor.visitTypeParameter(this)

  override fun getUseScope(): SearchScope {
    // Type parameter must only be inside a type parameter list.
    val owner = (parent as StarlarkTypeParameterList).parent
    return LocalSearchScope(owner)
  }
}
