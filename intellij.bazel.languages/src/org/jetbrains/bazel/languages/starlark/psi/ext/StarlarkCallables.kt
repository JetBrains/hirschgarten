package org.jetbrains.bazel.languages.starlark.psi.ext

import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallable
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkKeywordOnlyBoundary
import org.jetbrains.bazel.languages.starlark.psi.StarlarkMandatoryParameter
import org.jetbrains.bazel.languages.starlark.psi.StarlarkOptionalParameter
import org.jetbrains.bazel.languages.starlark.psi.StarlarkParameter
import org.jetbrains.bazel.languages.starlark.psi.StarlarkParameterList
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeAnnotation
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeAnnotationOwner
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeParameter
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeParameterOwner

@get:ApiStatus.Internal
val StarlarkCallable.parameters: List<StarlarkParameter>
  get() = parameterList?.parameters.orEmpty()

@get:ApiStatus.Internal
val StarlarkCallable.nonVariadicParameters: List<StarlarkParameter>
  get() = parameterList?.nonVariadicParameters.orEmpty()

@get:ApiStatus.Internal
val StarlarkParameterList.nonVariadicParameters: List<StarlarkParameter>
  get() = parameters.filter { it is StarlarkMandatoryParameter || it is StarlarkOptionalParameter }

/** The parameters and the bare `*` boundary, in source order. */
@get:ApiStatus.Internal
val StarlarkParameterList.signatureItems: List<StarlarkElement>
  get() = children
    .filterIsInstance<StarlarkElement>()
    .filter { it is StarlarkParameter || it is StarlarkKeywordOnlyBoundary }

@get:ApiStatus.Internal
val StarlarkParameterList.ownerCallable: StarlarkCallable?
  get() = parent as? StarlarkCallable

@get:ApiStatus.Internal
val StarlarkParameter.ownerCallable: StarlarkCallable?
  get() = (parent as? StarlarkParameterList)?.ownerCallable

@get:ApiStatus.Internal
val StarlarkTypeAnnotation.owner: StarlarkTypeAnnotationOwner?
  get() = parent as? StarlarkTypeAnnotationOwner

@get:ApiStatus.Internal
val StarlarkTypeAnnotation.ownerCallable: StarlarkCallable?
  get() = when (val owner = owner) {
    is StarlarkCallable -> owner
    is StarlarkParameter -> owner.ownerCallable
    else -> null
  }

@get:ApiStatus.Internal
val StarlarkTypeParameterOwner.typeParameters: List<StarlarkTypeParameter>
  get() = typeParameterList?.typeParameters.orEmpty()
