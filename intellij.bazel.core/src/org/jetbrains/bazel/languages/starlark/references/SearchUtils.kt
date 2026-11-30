package org.jetbrains.bazel.languages.starlark.references

import com.intellij.psi.PsiElement
import com.intellij.psi.util.elementType
import com.intellij.psi.util.parentOfType
import com.intellij.util.Processor
import org.jetbrains.bazel.languages.starlark.parser.generated.StarlarkTokenTypes
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeAnnotation
import org.jetbrains.bazel.languages.starlark.psi.expressions.StarlarkCompExpression
import org.jetbrains.bazel.languages.starlark.psi.functions.StarlarkCallable
import org.jetbrains.bazel.languages.starlark.psi.functions.StarlarkFunctionDeclaration
import org.jetbrains.bazel.languages.starlark.psi.functions.StarlarkParameter
import org.jetbrains.bazel.languages.starlark.psi.functions.StarlarkParameterList
import org.jetbrains.bazel.languages.starlark.psi.functions.StarlarkTypeParameter
import org.jetbrains.bazel.languages.starlark.psi.statements.StarlarkBindingStatement
import org.jetbrains.bazel.languages.starlark.psi.statements.StarlarkForStatement
import org.jetbrains.bazel.languages.starlark.psi.statements.StarlarkStatementContainer
import org.jetbrains.bazel.languages.starlark.psi.statements.StarlarkStatementList
import org.jetbrains.bazel.languages.starlark.psi.statements.StarlarkTypeAliasStatement
import org.jetbrains.bazel.languages.starlark.types.isStarlarkTypeAliasValue
import org.jetbrains.bazel.languages.starlark.utils.isInTypeExpression
import org.jetbrains.bazel.languages.starlark.utils.isValueName

internal object SearchUtils {
  /**
   * Invokes [processor] on each binding in the current scope as well as parent scopes of
   * [element] such that a binding is visited before any bindings it may shadow.
   *
   * https://github.com/bazelbuild/starlark/blob/6dd78ee3a66820a8b7571239946466cc702b209e/spec.md#name-binding-and-variables
   */
  fun searchInFile(element: PsiElement, processor: Processor<StarlarkElement>) {
    if (element.isInTypeExpression()) return searchVisibleInFile(element, processor)
    val typeAliasIsValue = element.project.isStarlarkTypeAliasValue()
    searchVisibleInFile(element, Processor { !it.isValueName(includeTypeAliases = typeAliasIsValue) || processor.process(it) })
  }

  private fun searchVisibleInFile(element: PsiElement, processor: Processor<StarlarkElement>) {
    if (!headerTypeParameters(element).all { processor.process(it) }) return
    var current: PsiElement? = element
    while (current != null) {
      val scopeRoot = findScopeRoot(current) ?: return
      if (!processBindingsInScope(
          scopeRoot,
          element = element,
          processor = processor,
          isScopeRoot = true,
        )
      ) {
        return
      }
      current = scopeRoot.parent
    }
  }

  private tailrec fun findScopeRoot(element: PsiElement): PsiElement? =
    when (element) {
      is StarlarkFile, is StarlarkCallable -> element
      // Default values of parameters and the return type refer to the parent scope of the function, not the function scope.
      is StarlarkParameterList -> findScopeRoot(element.parent.parent)
      is StarlarkTypeAnnotation if element.parent is StarlarkCallable -> findScopeRoot(element.parent.parent)
      else ->
        when (val parent = element.parent) {
          null -> null
          is StarlarkForStatement -> {
            // For-loop is scope root only when coming from its body (statement list)
            if (element is StarlarkStatementList) parent else findScopeRoot(parent)
          }
          is StarlarkCompExpression -> {
            // In a comprehension, the first 'for' resolves using the scope that contains the
            // comprehension, while all later 'for's resolve within the comprehension's scope.
            val inFirstFor =
              generateSequence(element) { it.prevSibling }
                .filter { it.elementType == StarlarkTokenTypes.FOR_KEYWORD || it.elementType == StarlarkTokenTypes.IF_KEYWORD }
                .take(2)
                .count() == 1
            if (inFirstFor) {
              findScopeRoot(parent)
            } else {
              parent
            }
          }

          else -> findScopeRoot(parent)
        }
    }

  // return true to continue processing or false to stop.
  private fun processBindingsInScope(
    scopeRoot: PsiElement,
    element: PsiElement,
    processor: Processor<StarlarkElement>,
    isScopeRoot: Boolean = false,
  ): Boolean =
    when (scopeRoot) {
      is StarlarkFile ->
        scopeRoot.searchInLoads(processor) &&
        scopeRoot.children.all { processBindingsInScope(it, element, processor) }

      is StarlarkCallable ->
        if (isScopeRoot) {
          scopeRoot.searchInParameters(processor) &&
          scopeRoot.ifTypeof<StarlarkFunctionDeclaration> {
            processBindingsInScope(
              it.getStatementList(),
              element,
              processor,
            ) &&
            it.searchInTypeParameters(processor)
          }
        } else {
          scopeRoot.ifTypeof<StarlarkFunctionDeclaration> { processor.process(it) }
        }

      is StarlarkStatementContainer ->
        scopeRoot.getStatementLists().all { processBindingsInScope(it, element, processor) } &&
        // Add loop variables only if this is the scope root (searching from inside
        // this for-loop) or if element is textually after this for-loop
        scopeRoot.ifTypeof<StarlarkForStatement> {
          if (isScopeRoot || element.textOffset > scopeRoot.textRange.endOffset)
            it.searchInLoopVariables(processor)
          else
            true
        }

      is StarlarkCompExpression -> scopeRoot.searchInComprehension(processor)
      is StarlarkStatementList -> scopeRoot.children.all { processBindingsInScope(it, element, processor) }
      is StarlarkBindingStatement -> scopeRoot.check(processor)
      is StarlarkTypeAliasStatement -> processor.process(scopeRoot)
      else -> true
    }

  /**
   * The type parameters that [element] sees before the scope around their owner.
   * An annotation of a parameter or of the return type sees the type parameters of its function.
   * The value of an alias sees the type parameters of the alias.
   */
  private fun headerTypeParameters(element: PsiElement): List<StarlarkTypeParameter> {
    val function = when (val owner = element.parentOfType<StarlarkTypeAnnotation>(withSelf = true)?.parent) {
      is StarlarkFunctionDeclaration -> owner
      is StarlarkParameter -> owner.parent?.parent as? StarlarkFunctionDeclaration
      else -> null
    }
    val typeParameterList = function?.getTypeParameterList() ?: element.parentOfType<StarlarkTypeAliasStatement>()?.getTypeParameterList()
    return typeParameterList?.getTypeParameters().orEmpty()
  }

  private fun StarlarkFunctionDeclaration.searchInTypeParameters(processor: Processor<StarlarkElement>): Boolean =
    getTypeParameters().all { processor.process(it) }

  private fun StarlarkCallable.searchInParameters(processor: Processor<StarlarkElement>): Boolean =
    getParameters().all { processor.process(it) }

  private fun StarlarkForStatement.searchInLoopVariables(processor: Processor<StarlarkElement>): Boolean =
    getLoopVariables().all { processor.process(it) }

  private fun StarlarkCompExpression.searchInComprehension(processor: Processor<StarlarkElement>): Boolean =
    getCompVariables().all { processor.process(it) }

  private inline fun <reified T : StarlarkElement> PsiElement.ifTypeof(body: (T) -> Boolean): Boolean =
    if (this is T)
      body(this)
    else
      true
}
