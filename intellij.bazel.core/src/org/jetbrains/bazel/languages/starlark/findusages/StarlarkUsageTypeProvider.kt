package org.jetbrains.bazel.languages.starlark.findusages

import com.intellij.psi.PsiElement
import com.intellij.psi.util.parentOfType
import com.intellij.usages.impl.rules.UsageType
import com.intellij.usages.impl.rules.UsageTypeProvider
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.config.BazelPluginBundle
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.StarlarkLoadStatement

@ApiStatus.Internal
object StarlarkUsageTypes {
  val CODE: UsageType = UsageType { BazelPluginBundle.message("findusages.starlark.code.usages") }
  val LOAD: UsageType = UsageType { BazelPluginBundle.message("findusages.starlark.load.usages") }
}

internal class StarlarkUsageTypeProvider : UsageTypeProvider {
  override fun getUsageType(element: PsiElement): UsageType? = when {
    element.containingFile !is StarlarkFile -> null
    element.parentOfType<StarlarkLoadStatement>() != null -> StarlarkUsageTypes.LOAD
    else -> StarlarkUsageTypes.CODE
  }
}
