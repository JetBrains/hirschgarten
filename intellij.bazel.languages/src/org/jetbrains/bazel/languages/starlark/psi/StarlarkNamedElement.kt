package org.jetbrains.bazel.languages.starlark.psi

import com.intellij.psi.PsiNameIdentifierOwner
import org.jetbrains.annotations.ApiStatus

/**
 * A function, a parameter, a type parameter, a type alias, a named load value, or a reference.
 */
@ApiStatus.Internal
interface StarlarkNamedElement : StarlarkElement, PsiNameIdentifierOwner
