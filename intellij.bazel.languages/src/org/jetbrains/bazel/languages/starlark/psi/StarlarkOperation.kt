package org.jetbrains.bazel.languages.starlark.psi

import com.intellij.psi.PsiElement
import org.jetbrains.annotations.ApiStatus

/** A binary expression, a prefix expression or an augmented assignment. */
@ApiStatus.Internal
interface StarlarkOperation : StarlarkElement {
  /** The operator token. For `+=`, it is `PLUSEQ`. For `not in`, it is `not`. */
  val operator: PsiElement
}
