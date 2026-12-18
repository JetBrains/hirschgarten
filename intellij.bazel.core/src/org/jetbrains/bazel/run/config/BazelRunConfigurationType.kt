package org.jetbrains.bazel.run.config

import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.configurations.SimpleConfigurationType
import com.intellij.openapi.components.BaseState
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.NotNullLazyValue
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.assets.BazelPluginIcons
import org.jetbrains.bazel.config.BazelPluginBundle
import org.jetbrains.bazel.config.BazelPluginConstants.BAZEL_DISPLAY_NAME

@ApiStatus.Internal
class BazelRunConfigurationType :
  SimpleConfigurationType(
    id = ID,
    icon =
      NotNullLazyValue.createValue {
        BazelPluginIcons.bazel
      },
    name = BAZEL_DISPLAY_NAME,
    description = BazelPluginBundle.message("runconfig.run.description", BAZEL_DISPLAY_NAME),
  ),
  DumbAware {
  override fun createTemplateConfiguration(project: Project): RunConfiguration = BazelRunConfiguration(project, "", this)

  override fun getOptionsClass(): Class<out BaseState> = BazelRunConfigurationOptions::class.java

  override fun isEditableInDumbMode(): Boolean = true

  companion object {
    const val ID: String = "BazelRunConfigurationType"

  }
}

@get:ApiStatus.Internal
val bazelRunConfigurationFactory: ConfigurationFactory
  get() = ConfigurationTypeUtil.findConfigurationType(BazelRunConfigurationType::class.java).configurationFactories.first()
