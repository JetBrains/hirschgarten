package org.jetbrains.bazel.languages.starlark.annotation

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.project.DumbAware
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiPolyVariantReference
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.languages.starlark.globbing.GlobPatternValidator
import org.jetbrains.bazel.languages.starlark.globbing.StarlarkGlob
import org.jetbrains.bazel.languages.starlark.globbing.StarlarkGlobCall
import org.jetbrains.bazel.languages.starlark.globbing.asGlobCallOrNull
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.decodedText
import org.jetbrains.bazel.languages.starlark.quickFixes.StarlarkGlobAllowEmptyQuickFix

internal class StarlarkGlobAnnotator : Annotator, DumbAware {
  override fun annotate(element: PsiElement, holder: AnnotationHolder) {
    val glob = (element as? StarlarkCallExpression)?.asGlobCallOrNull() ?: return
    annotateMalformedPatterns(glob, holder)
    annotateIncludePatternsMatchingNoFile(glob, holder)
    if (!isGlobValid(glob)) {
      holder
        .newAnnotation(HighlightSeverity.ERROR, StarlarkBundle.message("annotator.glob.empty"))
        .range(glob.calledExpression)
        .withFix(StarlarkGlobAllowEmptyQuickFix(glob.call))
        .create()
    }
  }

  /**
   * Marks each literal of the include list and of the exclude list that Bazel rejects.
   * [StarlarkGlob] skips these patterns.
   */
  private fun annotateMalformedPatterns(glob: StarlarkGlobCall, holder: AnnotationHolder) {
    annotateMalformedPatterns(glob.includeLiterals(), GlobPatternValidator::validateInclude, holder)
    annotateMalformedPatterns(glob.excludeLiterals(), GlobPatternValidator::validateExclude, holder)
  }

  private fun annotateMalformedPatterns(
    literals: List<StarlarkStringLiteralExpression>,
    validate: (String) -> String?,
    holder: AnnotationHolder,
  ) {
    for (literal in literals) {
      val error = validate(literal.decodedText ?: continue) ?: continue
      holder
        .newAnnotation(HighlightSeverity.ERROR, error)
        .range(literal)
        .create()
    }
  }

  /**
   * Marks each include pattern that matches no file, unless the 'allow_empty' argument is set to true.
   * Bazel does not require an exclude pattern to match a file.
   * [annotateMalformedPatterns] reports a malformed pattern.
   */
  private fun annotateIncludePatternsMatchingNoFile(glob: StarlarkGlobCall, holder: AnnotationHolder) {
    if (glob.isEmptyAllowed()) return
    val containingDirectory = glob.call.containingFile.parent?.virtualFile ?: return
    for (literal in glob.includeLiterals()) {
      val pattern = literal.decodedText ?: continue
      if (GlobPatternValidator.validateInclude(pattern) != null) continue
      if (StarlarkGlob.forPath(containingDirectory).addPattern(pattern).build().execute().isNotEmpty()) continue
      holder
        .newAnnotation(HighlightSeverity.WARNING, StarlarkBundle.message("annotator.glob.empty.pattern"))
        .range(literal)
        .withFix(StarlarkGlobAllowEmptyQuickFix(glob.call))
        .create()
    }
  }

  /**
   * The glob is valid if it resolves to a non-empty set of files,
   * or the 'allow_empty' argument is set to true.
   * A glob with unknown include patterns is valid, because the matcher cannot resolve it.
   */
  private fun isGlobValid(glob: StarlarkGlobCall): Boolean {
    if (glob.isEmptyAllowed() || !glob.areIncludePatternsKnown()) return true
    val matchedFiles = (glob.calledExpression.reference as? PsiPolyVariantReference)?.multiResolve(false) ?: return true
    return matchedFiles.isNotEmpty()
  }
}
