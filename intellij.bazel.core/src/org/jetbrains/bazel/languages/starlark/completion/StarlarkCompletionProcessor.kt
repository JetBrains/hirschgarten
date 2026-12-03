package org.jetbrains.bazel.languages.starlark.completion

import com.intellij.util.Processor
import org.jetbrains.bazel.languages.starlark.completion.lookups.StarlarkLoadLookupElement
import org.jetbrains.bazel.languages.starlark.completion.lookups.StarlarkLookupElement
import org.jetbrains.bazel.languages.starlark.completion.lookups.StarlarkNamedLookupElement
import org.jetbrains.bazel.languages.starlark.elements.StarlarkQuote
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkNamedElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLoadValue
import org.jetbrains.bazel.languages.starlark.psi.ext.stringContents

internal class StarlarkCompletionProcessor(
  val results: MutableMap<String, StarlarkLookupElement>,
  private val inputElement: StarlarkElement,
  private val inputWrapping: StarlarkQuote = StarlarkQuote.UNQUOTED,
) : Processor<StarlarkElement> {
  override fun process(currentElement: StarlarkElement): Boolean {
    if (currentElement == inputElement) return true
    processElement(currentElement)
    return true
  }

  private fun processElement(currentElement: StarlarkElement) =
    when (currentElement) {
      is StarlarkNamedElement -> processNamedElement(currentElement)
      is StarlarkStringLoadValue -> processLoadValue(currentElement)
      else -> {}
    }

  private fun processNamedElement(namedElement: StarlarkNamedElement) =
    namedElement.name?.let {
      results[it] = StarlarkNamedLookupElement(namedElement, inputWrapping)
    }

  private fun processLoadValue(stringLoadValue: StarlarkStringLoadValue) {
    results.putIfAbsent(stringLoadValue.stringLiteralExpression.stringContents, StarlarkLoadLookupElement(stringLoadValue))
  }
}
