package org.jetbrains.bazel.languages.starlark.references

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiReferenceBase
import org.jetbrains.bazel.languages.starlark.completion.StarlarkCompletionProcessor
import org.jetbrains.bazel.languages.starlark.completion.lookups.StarlarkLookupElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.identifier
import org.jetbrains.bazel.languages.starlark.psi.ext.isBinding
import org.jetbrains.bazel.languages.starlark.rename.StarlarkElementGenerator

internal class StarlarkLocalVariableReference(
  element: StarlarkReferenceExpression,
  soft: Boolean
) : PsiReferenceBase<StarlarkReferenceExpression>(element, TextRange(0, element.textLength), soft) {

  override fun resolve(): PsiElement? {
    val element = myElement ?: return null
    val processor = StarlarkResolveProcessor(mutableListOf(), element, element.name)
    element.referableBindings.all(processor::process)
    val resolved = processor.result.firstOrNull()
    if (!element.isBinding) return resolved
    return resolved?.takeIf {
      // take if it's reassignment in the same scope
      it.textOffset <= element.textOffset && it.useScope == element.useScope
    }
  }

  override fun getVariants(): Array<StarlarkLookupElement> =
    myElement?.let {
      val processor = StarlarkCompletionProcessor(mutableMapOf(), it)
      it.referableBindings.all(processor::process)
      processor.results.values.toTypedArray()
    } ?: emptyArray()

  override fun handleElementRename(name: String): PsiElement {
    val oldNode = myElement.identifier?.node ?: return myElement
    val newNode = StarlarkElementGenerator(myElement.project).createNameIdentifier(name)
    myElement.node.replaceChild(oldNode, newNode)
    return myElement
  }
}
