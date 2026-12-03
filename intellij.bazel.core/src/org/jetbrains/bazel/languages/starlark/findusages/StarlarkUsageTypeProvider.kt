package org.jetbrains.bazel.languages.starlark.findusages

import com.intellij.psi.PsiElement
import com.intellij.psi.util.parentOfType
import com.intellij.usages.impl.rules.UsageType
import com.intellij.usages.impl.rules.UsageTypeProvider
import org.jetbrains.bazel.config.BazelPluginBundle
import org.jetbrains.bazel.languages.starlark.psi.StarlarkLoadStatement

private val CODE_USAGE = UsageType { BazelPluginBundle.message("findusages.starlark.code.usages") }
private val LOAD_USAGE = UsageType { BazelPluginBundle.message("findusages.starlark.load.usages") }

internal class StarlarkUsageTypeProvider : UsageTypeProvider {
  override fun getUsageType(element: PsiElement): UsageType =
    if (element.parentOfType<StarlarkLoadStatement>() != null) {
      LOAD_USAGE
    } else {
      CODE_USAGE
    }
}
