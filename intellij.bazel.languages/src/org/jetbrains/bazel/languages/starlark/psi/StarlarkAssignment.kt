package org.jetbrains.bazel.languages.starlark.psi

import org.jetbrains.annotations.ApiStatus

/** An assignment `x = v` or an augmented assignment `x += v`. */
@ApiStatus.Internal
interface StarlarkAssignment : StarlarkElement {
  val leftHandSide: StarlarkExpression
  val rightHandSide: StarlarkExpression?
}
