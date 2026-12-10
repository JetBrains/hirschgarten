package org.jetbrains.bazel.languages.starlark.quickFixes

import com.intellij.modcommand.ActionContext
import com.intellij.modcommand.ModPsiUpdater
import com.intellij.modcommand.PsiUpdateModCommandAction
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression

internal class StarlarkEscapeBackslashQuickFix(
  literal: StarlarkStringLiteralExpression,
  private val backslashOffset: Int,
) : PsiUpdateModCommandAction<StarlarkStringLiteralExpression>(literal) {
  override fun getFamilyName(): String = StarlarkBundle.message("quickfix.escape.backslash")

  override fun invoke(context: ActionContext, element: StarlarkStringLiteralExpression, updater: ModPsiUpdater) {
    val text = element.text
    if (text.getOrNull(backslashOffset) != '\\') {
      return
    }
    element.updateText(text.substring(0, backslashOffset) + '\\' + text.substring(backslashOffset))
  }
}

internal class StarlarkConvertToRawStringQuickFix(
  literal: StarlarkStringLiteralExpression,
) : PsiUpdateModCommandAction<StarlarkStringLiteralExpression>(literal) {
  override fun getFamilyName(): String = StarlarkBundle.message("quickfix.convert.to.raw.string")

  override fun invoke(context: ActionContext, element: StarlarkStringLiteralExpression, updater: ModPsiUpdater) {
    element.updateText("r" + element.text)
  }
}
