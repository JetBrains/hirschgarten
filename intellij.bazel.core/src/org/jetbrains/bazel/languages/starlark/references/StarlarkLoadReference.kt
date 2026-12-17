package org.jetbrains.bazel.languages.starlark.references

import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiReferenceBase
import org.jetbrains.bazel.languages.starlark.completion.StarlarkCompletionProcessor
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.quote
import org.jetbrains.bazel.languages.starlark.psi.ext.stringContents
import org.jetbrains.bazel.languages.starlark.psi.ext.stringToken
import org.jetbrains.bazel.languages.starlark.rename.StarlarkElementGenerator

internal class StarlarkLoadReference(element: StarlarkStringLiteralExpression, val loadedFileReference: BazelLabelReference) :
  PsiReferenceBase<StarlarkStringLiteralExpression>(element, TextRange(0, element.textLength), false) {
  override fun resolve(): PsiElement? {
    val loadedFile = loadedFileReference.resolve() as? StarlarkFile ?: return null
    val name = element.stringContents
    val processor = StarlarkResolveNameProcessor(mutableListOf(), name)
    loadedFile.referableBindings.all(processor::process)
    return processor.result.firstOrNull()
  }

  override fun getVariants(): Array<LookupElement> {
    val loadedFile = loadedFileReference.resolve() as? StarlarkFile ?: return emptyArray()
    val processor = StarlarkCompletionProcessor(mutableMapOf(), element, element.quote)
    loadedFile.referableBindings.all(processor::process)
    return processor.results.values
      .filter { !it.name.startsWith("_") }
      .toTypedArray()
  }

  override fun handleElementRename(newElementName: String): PsiElement {
    val newNode = StarlarkElementGenerator(element.project).createStringLiteral(newElementName)
    element.node.replaceChild(element.stringToken, newNode)
    return element
  }
}
