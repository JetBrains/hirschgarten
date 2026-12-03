package org.jetbrains.bazel.languages.starlark.references

import com.intellij.util.Processor
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkNamedElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLoadValue
import org.jetbrains.bazel.languages.starlark.psi.ext.stringContents

internal class StarlarkResolveProcessor(
  val result: MutableList<StarlarkElement>,
  private val referenceElement: StarlarkElement,
  private val nameToResolve: String?,
) :
  Processor<StarlarkElement> {
  override fun process(currentElement: StarlarkElement): Boolean =
    when {
      currentElement == referenceElement -> true
      currentElement is StarlarkNamedElement && currentElement.name == nameToResolve -> !result.add(currentElement)
      currentElement is StarlarkStringLoadValue && nameToResolve == currentElement.stringContents -> addLoadTarget(currentElement)
      else -> true
    }

  private fun addLoadTarget(element: StarlarkStringLoadValue): Boolean {
    val resolved = element.stringLiteralExpression.reference?.resolve() as? StarlarkNamedElement ?: return true
    return !result.add(resolved)
  }
}
