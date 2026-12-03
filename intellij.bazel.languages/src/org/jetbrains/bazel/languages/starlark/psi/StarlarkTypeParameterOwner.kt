package org.jetbrains.bazel.languages.starlark.psi

import org.jetbrains.annotations.ApiStatus

/** A function or a type alias. */
@ApiStatus.Internal
interface StarlarkTypeParameterOwner : StarlarkElement {
  val typeParameterList: StarlarkTypeParameterList?
}
