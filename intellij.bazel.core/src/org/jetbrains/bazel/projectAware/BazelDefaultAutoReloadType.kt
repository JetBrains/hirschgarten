package org.jetbrains.bazel.projectAware

import com.intellij.openapi.externalSystem.autoimport.ExternalSystemProjectTrackerSettings.AutoReloadType
import com.intellij.openapi.externalSystem.autoimport.ExternalSystemProjectTrackerSettings.DefaultAutoReloadType
import com.intellij.openapi.externalSystem.model.ProjectSystemId
import org.jetbrains.bazel.config.BazelPluginConstants

internal class BazelDefaultAutoReloadType : DefaultAutoReloadType {
  override val systemId: ProjectSystemId get() = BazelPluginConstants.SYSTEM_ID

  override val autoReloadType: AutoReloadType get() = AutoReloadType.SELECTIVE
}
