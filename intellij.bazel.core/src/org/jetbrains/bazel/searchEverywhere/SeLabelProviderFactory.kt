// Copyright 2000-2026 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package org.jetbrains.bazel.searchEverywhere

import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.project.Project
import com.intellij.platform.searchEverywhere.SeItemsProvider
import com.intellij.platform.searchEverywhere.SeItemsProviderFactory
import org.jetbrains.bazel.config.BazelPluginConstants.SE_LABEL_PROVIDER_ID
import org.jetbrains.bazel.config.isBazelProject

/**
 * Creates [SeLabelProvider] for a Bazel project. Another project has no Bazel targets.
 */
internal class SeLabelProviderFactory : SeItemsProviderFactory {
  override val id: String get() = SE_LABEL_PROVIDER_ID

  override suspend fun getItemsProvider(project: Project?, dataContext: DataContext): SeItemsProvider? {
    if (project == null || !project.isBazelProject) return null
    return SeLabelProvider(project)
  }
}
