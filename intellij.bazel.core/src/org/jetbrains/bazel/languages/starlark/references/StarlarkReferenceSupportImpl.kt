package org.jetbrains.bazel.languages.starlark.references

import com.intellij.model.psi.PsiSymbolReference
import com.intellij.model.psi.PsiSymbolService
import com.intellij.psi.PsiReference
import org.jetbrains.bazel.languages.starlark.bazel.BazelGlobalFunctions
import org.jetbrains.bazel.languages.starlark.globbing.patternGlobCallOrNull
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkKeywordArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkLoadStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkLoadValue
import org.jetbrains.bazel.languages.starlark.psi.StarlarkPositionalArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceSupport
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.bazel.enclosingAttribute
import org.jetbrains.bazel.languages.starlark.psi.ext.bazel.isUseExtensionArgument
import org.jetbrains.bazel.languages.starlark.psi.ext.bazel.useExtensionLoadedFileNameLiteral
import org.jetbrains.bazel.languages.starlark.psi.ext.callByCallee
import org.jetbrains.bazel.languages.starlark.psi.ext.identifier
import org.jetbrains.bazel.languages.starlark.psi.ext.isBinding
import org.jetbrains.bazel.languages.starlark.psi.ext.isLoadedFileName
import org.jetbrains.bazel.languages.starlark.psi.ext.isQualified
import org.jetbrains.bazel.languages.starlark.psi.ext.loadedFileNameLiteral

@Suppress("UnstableApiUsage")
internal class StarlarkReferenceSupportImpl : StarlarkReferenceSupport {
  override fun getReference(element: StarlarkReferenceExpression): PsiReference? = with(element) {
    when {
      isBinding -> StarlarkLocalVariableReference(this, true)
      isThrowaway() -> null
      isQualified -> StarlarkQualifiedReferenceExpressionReference(this)
      callByCallee != null -> identifier?.let { StarlarkFunctionCallReference(this, it.textRangeInParent) }
      else -> StarlarkLocalVariableReference(this, false)
    }
  }

  override fun getReference(element: StarlarkPositionalArgumentExpression): PsiReference = StarlarkArgumentReference(element, element.textRange)

  override fun getReference(element: StarlarkKeywordArgumentExpression): PsiReference =
    StarlarkKeywordArgumentReference(element, element.identifier.textRangeInParent)

  override fun getOwnReferences(element: StarlarkKeywordArgumentExpression): Collection<PsiSymbolReference> =
    listOf(BazelGlobalFunctionArgumentReference(element))

  override fun getReference(element: StarlarkStringLiteralExpression): PsiReference? {
    with(element) {
      patternGlobCallOrNull()?.let { return StarlarkGlobPatternReference(this, it) }
      if (isInVisibilityList()) return StarlarkVisibilityReference(this)
      if (isLoadedFileName) return BazelLabelReference(this, true)
      val loadedFileNamePsi = when {
        isUseExtensionArgument() -> useExtensionLoadedFileNameLiteral()
        else -> {
          val load = (parent as? StarlarkLoadValue)?.parent as? StarlarkLoadStatement ?: return BazelLabelReference(this, true)
          load.loadedFileNameLiteral
        }
      } ?: return null
      val loadedFileReference = BazelLabelReference(loadedFileNamePsi, true)
      return if (loadedFileNamePsi == this) loadedFileReference else StarlarkLoadReference(this, loadedFileReference)
    }
  }

  override fun getOwnReferences(element: StarlarkCallExpression): Collection<PsiSymbolReference> {
    with(element) {
      val function = BazelGlobalFunctions.by(element) ?: return emptyList()
      return listOfNotNull(
        BazelGlobalFunctionReference(this, function),
        callee.reference?.let { PsiSymbolService.getInstance().asSymbolReference(it) },
      )
    }
  }
}

private fun StarlarkReferenceExpression.isThrowaway(): Boolean = name == "_"

private fun StarlarkStringLiteralExpression.isInVisibilityList(): Boolean = enclosingAttribute?.name in VISIBILITY_ATTRIBUTES

private val VISIBILITY_ATTRIBUTES = setOf("visibility", "default_visibility")
