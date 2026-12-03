package org.jetbrains.bazel.languages.starlark.psi

import org.jetbrains.annotations.ApiStatus

/** A parameter, an assignment, a declaration `x: T`, or a function. */
@ApiStatus.Internal
interface StarlarkTypeAnnotationOwner : StarlarkElement {
  /** The type after `:`. For a function, it is the return type after `->`. */
  val typeAnnotation: StarlarkTypeAnnotation?
}
