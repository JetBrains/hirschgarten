package org.jetbrains.bazel.languages.starlark.psi.impl

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.model.psi.PsiSymbolReference
import com.intellij.openapi.components.serviceOrNull
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiReference
import com.intellij.psi.impl.source.resolve.reference.ReferenceProvidersRegistry
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.SearchScope
import com.intellij.psi.util.parentOfType
import com.intellij.psi.util.parents
import com.intellij.util.PlatformIcons
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.psi.StarlarkAssignmentStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkBindingSite
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallable
import org.jetbrains.bazel.languages.starlark.psi.StarlarkComprehensionExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFilenameLoadValue
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFunctionDeclaration
import org.jetbrains.bazel.languages.starlark.psi.StarlarkKeywordArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkNamedElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkParameter
import org.jetbrains.bazel.languages.starlark.psi.StarlarkPositionalArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceSupport
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLoadValue
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeDeclarationStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeParameter
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeParameterOwner
import org.jetbrains.bazel.languages.starlark.psi.ext.bazel.isRuleTarget
import org.jetbrains.bazel.languages.starlark.psi.ext.identifier
import org.jetbrains.bazel.languages.starlark.psi.ext.isBinding
import org.jetbrains.bazel.languages.starlark.psi.ext.isFilePrivate
import org.jetbrains.bazel.languages.starlark.psi.ext.isTopLevel
import org.jetbrains.bazel.languages.starlark.psi.ext.ownerCallable
import org.jetbrains.bazel.languages.starlark.starlarkProjectScope
import javax.swing.Icon

@ApiStatus.Internal
open class StarlarkElementImpl(node: ASTNode) : ASTWrapperPsiElement(node), StarlarkElement {

  override fun getUseScope(): SearchScope = when (this) {
    is StarlarkFunctionDeclaration -> exportedUseScope() ?: fileUseScope()
    is StarlarkParameter -> localUseScope(ownerCallable)
    is StarlarkTypeParameter -> localUseScope(parentOfType<StarlarkTypeParameterOwner>())
    is StarlarkReferenceExpression -> referenceUseScope()
    is StarlarkCallExpression -> if (isRuleTarget) project.starlarkProjectScope() else fileUseScope()
    else -> fileUseScope()
  }

  override fun getIcon(flags: Int): Icon? = when (this) {
    is StarlarkFunctionDeclaration -> PlatformIcons.FUNCTION_ICON
    is StarlarkParameter -> PlatformIcons.PARAMETER_ICON
    is StarlarkReferenceExpression if isBinding -> PlatformIcons.VARIABLE_ICON
    is StarlarkStringLoadValue, is StarlarkFilenameLoadValue -> PlatformIcons.IMPORT_ICON
    else -> super.getIcon(flags)
  }

  override fun getName(): String? = when (this) {
    is StarlarkAssignmentStatement, is StarlarkTypeDeclarationStatement -> singleBoundName()
    is StarlarkKeywordArgumentExpression -> identifier.text
    else -> null
  }

  override fun getReference(): PsiReference? {
    val support = referenceSupport ?: return null
    return when (this) {
      is StarlarkReferenceExpression -> support.getReference(this)
      is StarlarkPositionalArgumentExpression -> support.getReference(this)
      is StarlarkKeywordArgumentExpression -> support.getReference(this)
      is StarlarkStringLiteralExpression -> support.getReference(this)
      else -> null
    }
  }

  override fun getReferences(): Array<PsiReference> = when (this) {
    is StarlarkStringLiteralExpression -> ReferenceProvidersRegistry.getReferencesFromProviders(this).takeIf { it.isNotEmpty() }
                                          ?: super.getReferences()
    else -> super.getReferences()
  }

  override fun getOwnReferences(): Collection<PsiSymbolReference> {
    val support = referenceSupport ?: return emptyList()
    return when (this) {
      is StarlarkCallExpression -> support.getOwnReferences(this)
      is StarlarkKeywordArgumentExpression -> support.getOwnReferences(this)
      else -> emptyList()
    }
  }

  override fun toString(): String {
    val text = "${javaClass.simpleName.removeSuffix("Impl")}(${node.elementType})"
    return when {
      this is StarlarkReferenceExpression && !isBinding -> text
      this is StarlarkNamedElement -> "$text('$name')"
      else -> text
    }
  }
}

private fun StarlarkBindingSite.singleBoundName(): String? = (targets.singleOrNull() as? StarlarkReferenceExpression)
  ?.takeIf { it.isBinding }
  ?.name

private val referenceSupport: StarlarkReferenceSupport?
  get() = serviceOrNull<StarlarkReferenceSupport>()

private fun StarlarkReferenceExpression.referenceUseScope(): SearchScope {
  if (!isBinding) return fileUseScope()
  val owner = parents(withSelf = false).firstOrNull { it is StarlarkComprehensionExpression || it is StarlarkCallable }
  return exportedUseScope() ?: localUseScope(owner)
}

private fun StarlarkNamedElement.exportedUseScope(): SearchScope? =
  project.starlarkProjectScope().takeIf { isTopLevel && !isFilePrivate }

private fun StarlarkElement.localUseScope(owner: PsiElement?): SearchScope = owner?.let(::LocalSearchScope) ?: fileUseScope()

private fun StarlarkElement.fileUseScope(): SearchScope = LocalSearchScope(containingFile)
