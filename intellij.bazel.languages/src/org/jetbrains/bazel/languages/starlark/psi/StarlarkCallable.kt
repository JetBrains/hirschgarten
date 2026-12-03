package org.jetbrains.bazel.languages.starlark.psi

import org.jetbrains.annotations.ApiStatus

/** A function or a lambda. */
@ApiStatus.Internal
interface StarlarkCallable : StarlarkElement {
  val parameterList: StarlarkParameterList?
}
