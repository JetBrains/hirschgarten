package org.jetbrains.bazel.languages.starlark.annotation

import com.intellij.codeInspection.util.InspectionMessage
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.psi.PsiElement
import com.intellij.psi.util.startOffset
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.languages.starlark.lexer.StarlarkEscapeProblem
import org.jetbrains.bazel.languages.starlark.lexer.StarlarkStringPart
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.stringParts
import org.jetbrains.bazel.languages.starlark.psi.ext.textWithQuotes
import org.jetbrains.bazel.languages.starlark.quickFixes.StarlarkConvertToRawStringQuickFix
import org.jetbrains.bazel.languages.starlark.quickFixes.StarlarkEscapeBackslashQuickFix

private const val TRIPLE_QUOTE = "\"\"\""
private const val TRIPLE_APOSTROPHE = "\'\'\'"

internal class StarlarkStringAnnotator : Annotator {
  override fun annotate(element: PsiElement, holder: AnnotationHolder) {
    if (element is StarlarkStringLiteralExpression) {
      element.textWithQuotes.annotateUnterminated(element, holder)
      annotateInvalidEscapes(element, holder)
    }
  }

  private fun annotateInvalidEscapes(literal: StarlarkStringLiteralExpression, holder: AnnotationHolder) {
    val parts = literal.stringParts
    val invalidEscapes = parts.filterIsInstance<StarlarkStringPart.InvalidEscape>()
    if (invalidEscapes.isEmpty()) {
      return
    }
    val canBeRaw = parts.all { it.keepsValueInRawString() }
    for (escape in invalidEscapes) {
      val message = when (escape.problem) {
        StarlarkEscapeProblem.UNKNOWN_ESCAPE ->
          StarlarkBundle.message("annotator.invalid.escape.sequence", escape.range.substring(literal.text))

        StarlarkEscapeProblem.OCTAL_OUT_OF_RANGE -> StarlarkBundle.message("annotator.octal.escape.out.of.range")
      }
      var annotation = holder.newAnnotation(HighlightSeverity.ERROR, message)
        .range(escape.range.shiftRight(literal.startOffset))
        .withFix(StarlarkEscapeBackslashQuickFix(literal, escape.range.startOffset))
      if (canBeRaw) {
        annotation = annotation.withFix(StarlarkConvertToRawStringQuickFix(literal))
      }
      annotation.create()
    }
  }

  private fun StarlarkStringPart.keepsValueInRawString(): Boolean =
    when (this) {
      is StarlarkStringPart.Text -> true
      is StarlarkStringPart.Escape, is StarlarkStringPart.LineContinuation -> false
      is StarlarkStringPart.InvalidEscape ->
        when (problem) {
          StarlarkEscapeProblem.UNKNOWN_ESCAPE -> true
          StarlarkEscapeProblem.OCTAL_OUT_OF_RANGE -> false
        }
    }

  private fun String.annotateUnterminated(element: PsiElement, holder: AnnotationHolder) =
    when {
      isTripleQuoteUnterminated() ->
        holder.annotate(
          element = element,
          message = StarlarkBundle.message("annotator.missing.closing.triple.quote"),
        )

      isSingleQuoteUnterminated() ->
        holder.annotate(
          element = element,
          message = StarlarkBundle.message("annotator.missing.closing.quote", first()),
        )

      else -> {}
    }

  private fun String.isTripleQuoted(): Boolean = startsWith(TRIPLE_QUOTE) || startsWith(TRIPLE_APOSTROPHE)

  private fun String.isSingleQuoteUnterminated(): Boolean = length == 1 || first() != last() || hasOddNumberOfPrecedingBackslashes()

  private fun String.isTripleQuoteUnterminated(): Boolean = isTripleQuoted() && (length < 6 || take(3) != takeLast(3))

  private fun String.hasOddNumberOfPrecedingBackslashes(): Boolean = dropLast(1).takeLastWhile { it == '\\' }.length % 2 == 1

  private fun AnnotationHolder.annotate(element: PsiElement, @InspectionMessage message: String) {
    newAnnotation(HighlightSeverity.ERROR, message).range(element).create()
  }
}
