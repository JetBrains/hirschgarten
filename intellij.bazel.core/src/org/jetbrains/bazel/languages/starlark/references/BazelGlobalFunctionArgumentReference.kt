package org.jetbrains.bazel.languages.starlark.references

import com.intellij.model.Symbol
import com.intellij.model.psi.PsiSymbolReference
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import org.jetbrains.bazel.languages.starlark.bazel.BazelGlobalFunctions
import org.jetbrains.bazel.languages.starlark.bazel.hasNameOrAlias
import org.jetbrains.bazel.languages.starlark.documentation.BazelGlobalFunctionArgumentDocumentationSymbol
import org.jetbrains.bazel.languages.starlark.psi.StarlarkKeywordArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.identifier
import org.jetbrains.bazel.languages.starlark.psi.ext.ownerCall

@Suppress("UnstableApiUsage")
internal class BazelGlobalFunctionArgumentReference(val element: StarlarkKeywordArgumentExpression) : PsiSymbolReference {
  override fun getElement(): PsiElement = element

  override fun getRangeInElement(): TextRange = element.identifier.textRangeInParent

  override fun resolveReference(): Collection<Symbol?> {
    val callExpression = element.ownerCall ?: return emptyList()
    val argumentName = element.identifier.text
    val function = BazelGlobalFunctions.by(callExpression) ?: return emptyList()
    val arg = function.params.find { it.hasNameOrAlias(argumentName) } ?: return emptyList()
    return listOf(BazelGlobalFunctionArgumentDocumentationSymbol(arg, element.project))
  }
}
