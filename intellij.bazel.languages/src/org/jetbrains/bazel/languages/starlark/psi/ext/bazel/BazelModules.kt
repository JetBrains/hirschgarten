package org.jetbrains.bazel.languages.starlark.psi.ext.bazel

import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.arguments
import org.jetbrains.bazel.languages.starlark.psi.ext.calledFunctionName
import org.jetbrains.bazel.languages.starlark.psi.ext.ownerCall
import org.jetbrains.bazel.languages.starlark.psi.ext.positionalArgumentByValue

@ApiStatus.Internal
fun StarlarkStringLiteralExpression.isUseExtensionArgument(): Boolean = positionalArgumentByValue
  ?.ownerCall
  ?.calledFunctionName == "use_extension"

@ApiStatus.Internal
fun StarlarkStringLiteralExpression.useExtensionLoadedFileNameLiteral(): StarlarkStringLiteralExpression? = positionalArgumentByValue
  ?.ownerCall
  ?.arguments
  ?.firstOrNull()
  ?.expression as? StarlarkStringLiteralExpression
