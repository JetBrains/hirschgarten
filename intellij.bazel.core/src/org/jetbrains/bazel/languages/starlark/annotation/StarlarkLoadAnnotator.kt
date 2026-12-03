package org.jetbrains.bazel.languages.starlark.annotation

import com.intellij.codeInsight.intention.IntentionAction
import com.intellij.ide.BrowserUtil
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.SingleRootFileViewProvider
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFilenameLoadValue
import org.jetbrains.bazel.languages.starlark.psi.StarlarkLoadValue
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.references.BazelLabelReference
import org.jetbrains.bazel.languages.starlark.references.StarlarkLoadReference

internal class StarlarkLoadAnnotator : Annotator, DumbAware {
  override fun annotate(element: PsiElement, holder: AnnotationHolder) {
    if (element !is StarlarkStringLiteralExpression) return
    when (element.parent) {
      is StarlarkFilenameLoadValue -> if (isTooLargeLoadedFile(element)) {
        holder.annotateInfoWithFix(
          element = element,
          message = StarlarkBundle.message("annotator.too.large.file"),
          fix = OpenCodeInsightFileSizeHelpAction(),
        )
      }
      is StarlarkLoadValue -> if (isNotResolvable(element)) {
        holder.annotateError(
          element = element,
          message = StarlarkBundle.message("annotator.unresolved.reference", element.text),
        )
      }
    }
  }

  private fun isNotResolvable(element: StarlarkStringLiteralExpression): Boolean {
    val reference = element.reference ?: return true
    val loadReference = reference as? StarlarkLoadReference ?: return false
    return loadReference.loadedFileReference.resolve() is StarlarkFile && !reference.isSoft && reference.resolve() == null
  }

  private fun isTooLargeLoadedFile(element: StarlarkStringLiteralExpression): Boolean {
    val reference = element.reference as? BazelLabelReference ?: return false
    val loadedFile = reference.resolve() as? PsiFile ?: return false
    val virtualFile = loadedFile.virtualFile ?: return false
    return loadedFile !is StarlarkFile && SingleRootFileViewProvider.isTooLargeForIntelligence(virtualFile)
  }

  private class OpenCodeInsightFileSizeHelpAction : IntentionAction {
    override fun getText(): String = StarlarkBundle.message("quickfix.open.code.insight.file.size.help")

    override fun getFamilyName(): String = text

    override fun isAvailable(project: Project, editor: Editor?, file: PsiFile?): Boolean = true

    override fun invoke(project: Project, editor: Editor?, file: PsiFile?) {
      BrowserUtil.browse("https://www.jetbrains.com/help/idea/tuning-the-ide.html#-v6psi5_124")
    }

    override fun startInWriteAction(): Boolean = false
  }
}
