package org.jetbrains.bazel.languages.starlark.annotation

import com.intellij.codeInsight.daemon.SyntheticPsiFileSupport
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbService
import com.intellij.psi.PsiElement
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.elementType
import com.intellij.ui.JBColor
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.languages.starlark.index.StarlarkLoadsIndex
import org.jetbrains.bazel.languages.starlark.parser.generated.StarlarkTokenTypes
import org.jetbrains.bazel.languages.starlark.psi.StarlarkAssignmentStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkKeywordVariadicParameter
import org.jetbrains.bazel.languages.starlark.psi.StarlarkNamedElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeDeclarationStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkVariadicParameter
import org.jetbrains.bazel.languages.starlark.psi.ext.bindingSite
import org.jetbrains.bazel.languages.starlark.psi.ext.isBinding
import org.jetbrains.bazel.languages.starlark.psi.ext.isTopLevel
import org.jetbrains.bazel.languages.starlark.psi.ext.presentableKind
import java.awt.Font

private val UNUSED_TEXT_ATTRIBUTES = TextAttributes(JBColor.GRAY, null, null, null, Font.PLAIN)

internal class StarlarkDeclarationAnnotator : Annotator, DumbAware {
  override fun annotate(element: PsiElement, holder: AnnotationHolder) {
    val declaration = element.declaredElement() ?: return
    if (declaration.isUnused()) holder.annotateUnused(element, declaration)
  }

  private fun PsiElement.declaredElement(): StarlarkNamedElement? {
    if (elementType != StarlarkTokenTypes.IDENTIFIER) return null
    val declaration = parent as? StarlarkNamedElement ?: return null
    if (declaration.nameIdentifier != this) return null
    return declaration.takeIf { it !is StarlarkVariadicParameter && it !is StarlarkKeywordVariadicParameter }
  }

  private fun StarlarkNamedElement.isUnused(): Boolean {
    // Not a variable — unused if it does not refer to anything and is also unreferenced.
    if (this !is StarlarkReferenceExpression) return reference?.resolve() == null && isUnreferenced()
    // If a variable is not inside assignment, we consider it a fresh declaration
    if (!isInsideBindingStatement()) return isUnreferenced()
    val originalAssignment = reference?.resolve() ?: return isUnreferenced()
    // A reassignment is unused only when the canonical (first) binding itself is
    // unreferenced — i.e. nothing besides other reassignments refers to it.
    return originalAssignment.isUnreferenced()
  }

  private fun PsiElement.isUnreferenced(): Boolean {
    if (shouldSkipUnreferencedCheck()) return false
    val scope = useScope
    if (scope is GlobalSearchScope && this is StarlarkNamedElement && StarlarkLoadsIndex.isLoaded(this, scope)) return false
    // if not accessed externally, check for local usages
    val limitedScope = scope.intersectWith(LocalSearchScope(this.containingFile))
    val references = ReferencesSearch.search(this, limitedScope)
    if (this !is StarlarkReferenceExpression) return references.none()
    // Variable is unreferenced if only reassignments refer to it.
    return references.none { (it.element as? StarlarkReferenceExpression)?.isBinding != true }
  }

  private fun PsiElement.shouldSkipUnreferencedCheck(): Boolean {
    if (!isStarlarkTopLevel() && isExplicitlyUnused()) return true
    // it should be possible to always check local declarations usage
    if (useScope !is GlobalSearchScope) return false
    return DumbService.isDumb(project) || SyntheticPsiFileSupport.isOutsiderFile(containingFile.virtualFile)
  }

  // In Starlark, _-prefixed names signal intentionally unused declarations (like Python's _ convention).
  private fun PsiElement.isExplicitlyUnused() = when (this) {
    is StarlarkNamedElement -> name?.startsWith("_") == true
    else -> false
  }

  private fun PsiElement.isStarlarkTopLevel() = this is StarlarkNamedElement && isTopLevel

  private fun StarlarkReferenceExpression.isInsideBindingStatement(): Boolean =
    bindingSite.let { it is StarlarkAssignmentStatement || it is StarlarkTypeDeclarationStatement }

  private fun AnnotationHolder.annotateUnused(element: PsiElement, declaration: StarlarkNamedElement) {
    val kind = declaration.presentableKind?.replaceFirstChar { it.uppercase() }.orEmpty()
    newAnnotation(
      HighlightSeverity.WEAK_WARNING,
      StarlarkBundle.message("annotator.unused.declaration", kind, declaration.name ?: ""),
    ).range(element).enforcedTextAttributes(UNUSED_TEXT_ATTRIBUTES).create()
  }
}
