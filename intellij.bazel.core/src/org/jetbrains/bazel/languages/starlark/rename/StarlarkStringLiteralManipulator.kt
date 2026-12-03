package org.jetbrains.bazel.languages.starlark.rename

import com.intellij.openapi.util.TextRange
import com.intellij.psi.AbstractElementManipulator
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.isRaw
import org.jetbrains.bazel.languages.starlark.psi.ext.quote
import org.jetbrains.bazel.languages.starlark.psi.ext.stringContentsOffset
import org.jetbrains.bazel.languages.starlark.psi.ext.stringToken
import org.jetbrains.bazel.languages.starlark.psi.impl.StarlarkStringLiteralEscaper

/**
 * Allows the platform to change the contents of a Starlark string literal, e.g. when renaming a referenced target or
 * when a fragment of a language injected into the literal is edited. New content is escaped as needed for the kind of
 * string literal. A raw string literal stays raw as long as the new content can be represented in it; otherwise (e.g.
 * if the content contains a quote), it is turned into a regular string literal with the same value.
 */
internal class StarlarkStringLiteralManipulator : AbstractElementManipulator<StarlarkStringLiteralExpression>() {
  override fun handleContentChange(
    element: StarlarkStringLiteralExpression,
    range: TextRange,
    newContent: String,
  ): StarlarkStringLiteralExpression {
    val contentRange = getRangeInElement(element)
    if (!contentRange.contains(range)) return element
    val oldText = element.text
    val quote = element.quote
    val newText =
      if (!element.isRaw) {
        oldText.take(range.startOffset) + StarlarkStringLiteralEscaper.escape(newContent, quote) + oldText.substring(range.endOffset)
      }
      else {
        // Raw strings have no escape sequences, so the contents are the value.
        val newRawContent =
          oldText.substring(contentRange.startOffset, range.startOffset) + newContent +
          oldText.substring(range.endOffset, contentRange.endOffset)
        if (StarlarkStringLiteralEscaper.isRepresentableAsRaw(newRawContent, quote)) {
          oldText.take(range.startOffset) + newContent + oldText.substring(range.endOffset)
        }
        else {
          val prefix = oldText.substring(0, contentRange.startOffset - quote.quote.length).replace("r", "", ignoreCase = true)
          prefix + quote.wrap(StarlarkStringLiteralEscaper.escape(newRawContent, quote))
        }
      }
    element.stringToken.replaceWithText(newText)
    return element
  }

  override fun getRangeInElement(element: StarlarkStringLiteralExpression): TextRange = element.stringContentsOffset
}
