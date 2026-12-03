package org.jetbrains.bazel.languages.starlark.psi

import org.jetbrains.annotations.ApiStatus

/** An assignment, a declaration `x: T`, a `for` statement or a comprehension. Each one binds the names in its targets. */
@ApiStatus.Internal
interface StarlarkBindingSite : StarlarkElement {
  /** The left side, or each part between `for` and `in`. */
  val targets: List<StarlarkExpression>
}
