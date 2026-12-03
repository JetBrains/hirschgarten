package org.jetbrains.bazel.languages.starlark.psi

import org.jetbrains.annotations.ApiStatus

/** A type alias or a type parameter. Without type checking, Bazel binds neither of them as a value. */
@ApiStatus.Internal
interface StarlarkTypeDeclaration : StarlarkNamedElement
