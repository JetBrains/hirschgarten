// Copyright 2000-2026 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package org.jetbrains.bazel.searchEverywhere

import com.intellij.ide.util.EditorHelper
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.NlsSafe
import com.intellij.platform.searchEverywhere.SeItem
import com.intellij.platform.searchEverywhere.SeItemsPreviewProvider
import com.intellij.platform.searchEverywhere.SeItemsProvider
import com.intellij.platform.searchEverywhere.SeParams
import com.intellij.platform.searchEverywhere.SePreviewInfo
import com.intellij.platform.searchEverywhere.presentations.SeBasicItemPresentationBuilder
import com.intellij.platform.searchEverywhere.presentations.SeItemPresentation
import com.intellij.platform.searchEverywhere.providers.target.SeTargetItemsProvider
import com.intellij.pom.Navigatable
import com.intellij.psi.PsiElement
import com.intellij.psi.codeStyle.NameUtil
import com.intellij.psi.util.PsiAwareObject
import com.intellij.util.text.matching.MatchingMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.annotations.Nls
import org.jetbrains.bazel.assets.BazelPluginIcons
import org.jetbrains.bazel.config.BazelPluginConstants
import org.jetbrains.bazel.config.BazelPluginConstants.SE_LABEL_PROVIDER_ID
import org.jetbrains.bazel.languages.starlark.references.resolveLabel
import org.jetbrains.bazel.languages.starlark.repomapping.toShortString
import org.jetbrains.bazel.target.targetStorage
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * A Bazel target that matches the query. [element] is the declaration of the target, or its build file when the target comes from a macro.
 *
 * The item is its own raw object. [findElement] gives [element] to the Find tool window.
 */
@ApiStatus.Internal
class SeLabelItem(val displayName: @NlsSafe String, val element: PsiElement, private val weight: Int) : SeItem, PsiAwareObject {
  override fun weight(): Int = weight

  override suspend fun presentation(): SeItemPresentation =
    SeBasicItemPresentationBuilder()
      .withIcon(BazelPluginIcons.bazel)
      .withText(displayName)
      .build()

  override fun findElement(project: Project): PsiElement? = element.takeIf { it.isValid }
}

/**
 * Finds the Bazel targets of [project] whose label matches the query, and opens the selected target in the editor.
 *
 * A target whose label resolves to no element is left out. The items give their element to the data snapshot and to the preview.
 */
@ApiStatus.Internal
class SeLabelProvider(private val project: Project) : SeItemsProvider, SeItemsPreviewProvider {
  override val id: String get() = SE_LABEL_PROVIDER_ID
  override val displayName: @Nls String get() = BazelPluginConstants.BAZEL_DISPLAY_NAME

  /** The disposables that a preview fetch opens, released in [dispose]. */
  private val previewDisposables = ConcurrentLinkedQueue<Disposable>()

  override suspend fun collectItems(params: SeParams, collector: SeItemsProvider.Collector) {
    val pattern = params.inputQuery
    if (pattern.isBlank()) return
    val matcher = NameUtil.buildMatcher("*$pattern")
      .withSeparators("@/:")
      .typoTolerant()
      .withMatchingMode(MatchingMode.IGNORE_CASE)
      .build()

    for (label in project.targetStorage.allTargets()) {
      val fullString = label.toString()
      if (!matcher.matches(fullString)) continue
      val item = readAction {
        val element = resolveLabel(project, label) ?: return@readAction null
        SeLabelItem(label.toShortString(project), element, matcher.matchingDegree(fullString))
      } ?: continue
      if (!collector.put(item)) return
    }
  }

  override suspend fun itemSelected(item: SeItem, modifiers: Int, searchText: String): Boolean {
    val element = elementOf(item) ?: return false
    withContext(Dispatchers.EDT) {
      EditorHelper.openInEditor(element, true, true)
    }
    return true
  }

  override suspend fun canBeShownInFindResults(): Boolean = true

  override fun addDataForItem(item: SeItem, sink: DataSink) {
    val element = elementOf(item) ?: return
    sink.lazy(CommonDataKeys.PSI_ELEMENT) { element }
    (element as? Navigatable)?.let { navigatable -> sink.lazy(CommonDataKeys.NAVIGATABLE) { navigatable } }
  }

  override fun getPsiElementForItem(item: SeItem): PsiElement? = elementOf(item)

  override fun getNavigatableForItem(item: SeItem): Navigatable? = elementOf(item) as? Navigatable

  override suspend fun getPreviewInfo(item: SeItem, project: Project): SePreviewInfo? {
    val element = elementOf(item) ?: return null
    return SeTargetItemsProvider.fetchPreviewInfo(element, project) { previewDisposables.add(it) }
  }

  override fun dispose() {
    previewDisposables.forEach { Disposer.dispose(it) }
    previewDisposables.clear()
  }

  private fun elementOf(item: SeItem): PsiElement? = (item as? SeLabelItem)?.element
}
