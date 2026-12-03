package org.jetbrains.bazel.languages.starlark.psi.ext

import com.intellij.psi.PsiElement
import com.intellij.psi.util.siblings
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFilenameLoadValue
import org.jetbrains.bazel.languages.starlark.psi.StarlarkLoadStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkLoadValue
import org.jetbrains.bazel.languages.starlark.psi.StarlarkNamedLoadValue
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLoadValue

@get:ApiStatus.Internal
val StarlarkFile.topLevelLoads: Sequence<StarlarkLoadStatement>
  get() = firstChild?.siblings().orEmpty().filterIsInstance<StarlarkLoadStatement>()

@get:ApiStatus.Internal
val StarlarkLoadStatement.loadedFileNameLiteral: StarlarkStringLiteralExpression?
  get() = loadValues.filterIsInstance<StarlarkFilenameLoadValue>().firstOrNull()?.stringLiteralExpression

@get:ApiStatus.Internal
val StarlarkStringLiteralExpression.isLoadedFileName: Boolean
  get() = parent is StarlarkFilenameLoadValue

@get:ApiStatus.Internal
val StarlarkLoadStatement.loadedSymbols: List<StarlarkLoadValue>
  get() = loadValues.filterNot { it is StarlarkFilenameLoadValue }

@get:ApiStatus.Internal
val StarlarkLoadValue.localName: String?
  get() = when (this) {
    is StarlarkNamedLoadValue -> name
    is StarlarkStringLoadValue -> stringContents
    else -> null
  }

@get:ApiStatus.Internal
val StarlarkLoadValue.localNameElement: PsiElement?
  get() = when (this) {
    is StarlarkNamedLoadValue -> nameIdentifier
    is StarlarkStringLoadValue -> stringLiteralExpression
    else -> null
  }

@get:ApiStatus.Internal
val StarlarkLoadValue.stringLiteralExpression: StarlarkStringLiteralExpression?
  get() = when (this) {
    is StarlarkFilenameLoadValue -> stringLiteralExpression
    is StarlarkStringLoadValue -> stringLiteralExpression
    is StarlarkNamedLoadValue -> stringLiteralExpression
    else -> null
  }

@get:ApiStatus.Internal
val StarlarkLoadValue.stringContents: String?
  get() = stringLiteralExpression?.stringContents
