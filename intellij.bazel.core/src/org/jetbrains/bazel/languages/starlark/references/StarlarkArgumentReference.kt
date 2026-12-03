package org.jetbrains.bazel.languages.starlark.references

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiReferenceBase
import org.jetbrains.bazel.languages.starlark.completion.lookups.StarlarkLookupElement
import org.jetbrains.bazel.languages.starlark.completion.lookups.StarlarkParameterLookupElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkArgument
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFunctionDeclaration
import org.jetbrains.bazel.languages.starlark.psi.ext.keywordArgumentNames
import org.jetbrains.bazel.languages.starlark.psi.ext.nonVariadicParameters
import org.jetbrains.bazel.languages.starlark.psi.ext.ownerCall

internal open class StarlarkArgumentReference(element: StarlarkArgument, range: TextRange) :
  PsiReferenceBase<StarlarkArgument>(element, range, true) {
  override fun resolve(): PsiElement? = null

  override fun getVariants(): Array<StarlarkLookupElement> {
    val originalFunction = resolveFunction() ?: return emptyArray()
    val passedArgumentNames = element.ownerCall?.keywordArgumentNames.orEmpty()
    return originalFunction
      .nonVariadicParameters
      .filterNot { it.name in passedArgumentNames }
      .map { StarlarkParameterLookupElement(it) }
      .toTypedArray()
  }

  fun resolveFunction(): StarlarkFunctionDeclaration? = element.ownerCall?.callee?.reference?.resolve() as? StarlarkFunctionDeclaration
}
