package org.jetbrains.bazel.languages.starlark.completion.lookups

import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLoadValue
import org.jetbrains.bazel.languages.starlark.psi.ext.stringContents
import javax.swing.Icon

internal class StarlarkLoadLookupElement(
  val element: StarlarkStringLoadValue
) : StarlarkLookupElement(element.stringLiteralExpression.stringContents) {
  override val icon: Icon?
    get() = element.getIcon(0)
}
