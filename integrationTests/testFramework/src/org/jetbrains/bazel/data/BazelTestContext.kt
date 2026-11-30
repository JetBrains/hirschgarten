package org.jetbrains.bazel.data

import com.intellij.ide.starter.extended.clion.CppTestContext
import com.intellij.ide.starter.extended.clion.LanguageEngine
import com.intellij.ide.starter.extended.clion.clionAdditionalModules
import com.intellij.ide.starter.models.IdeInfo
import com.intellij.tools.ide.starter.product.clion.CLion
import com.intellij.tools.ide.starter.product.goland.GoLand
import com.intellij.tools.ide.starter.product.idea.ultimate.IdeaUltimate
import com.intellij.tools.ide.starter.product.pycharm.PyCharm

enum class BazelTestContext {
  IDEA,
  GOLAND,
  PYCHARM,
  CLION,
  IDEA_GO_PLUGIN,
  IDEA_DEVKIT_PLUGIN,
  IDEA_CPP_PLUGIN,
  ;

  fun getIdeInfo(): IdeInfo = when(this) {
    IDEA -> IdeInfo.IdeaUltimate
    GOLAND -> IdeInfo.GoLand
    PYCHARM -> IdeInfo.PyCharm
    CLION -> IdeInfo.CLion
    IDEA_GO_PLUGIN -> IdeInfo.IdeaUltimate.copy(
      additionalModules = IdeInfo.IdeaUltimate.additionalModules + listOf("intellij.go.plugin", "intellij.go.syntax.plugin")
    )
    IDEA_DEVKIT_PLUGIN -> IdeInfo.IdeaUltimate.copy(additionalModules = IdeInfo.IdeaUltimate.additionalModules + listOf("intellij.devkit"))
    IDEA_CPP_PLUGIN -> IdeInfo.IdeaUltimate.copy(
      additionalModules = IdeInfo.IdeaUltimate.additionalModules + clionAdditionalModules(CppTestContext.CPP_PLUGIN, LanguageEngine.NOVA),
    )
  }
}
