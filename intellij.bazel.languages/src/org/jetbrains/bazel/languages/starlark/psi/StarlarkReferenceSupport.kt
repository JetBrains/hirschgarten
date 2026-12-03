package org.jetbrains.bazel.languages.starlark.psi

import com.intellij.model.psi.PsiSymbolReference
import com.intellij.psi.PsiReference
import org.jetbrains.annotations.ApiStatus

/**
 * Builds references for Starlark PSI elements.
 * The PSI has no references when no implementation is registered.
 */
@ApiStatus.Internal
interface StarlarkReferenceSupport {
  fun getReference(element: StarlarkReferenceExpression): PsiReference?

  fun getReference(element: StarlarkPositionalArgumentExpression): PsiReference

  fun getReference(element: StarlarkKeywordArgumentExpression): PsiReference?

  fun getOwnReferences(element: StarlarkKeywordArgumentExpression): Collection<PsiSymbolReference>

  fun getReference(element: StarlarkStringLiteralExpression): PsiReference?

  fun getOwnReferences(element: StarlarkCallExpression): Collection<PsiSymbolReference>
}
