package org.jetbrains.bazel.languages.starlark.completion

import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionProvider
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.CompletionType
import com.intellij.openapi.progress.runBlockingCancellable
import com.intellij.patterns.PlatformPatterns.psiElement
import com.intellij.psi.util.parentOfType
import com.intellij.util.PlatformIcons
import com.intellij.util.ProcessingContext
import org.jetbrains.bazel.languages.starlark.StarlarkLanguage
import org.jetbrains.bazel.languages.starlark.bazel.bzlmod.BazelModuleRegistryService
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.bazel.nameArgumentValue
import org.jetbrains.bazel.languages.starlark.psi.ext.calledFunctionName
import org.jetbrains.bazel.languages.starlark.psi.ext.keywordArgumentByValue

internal class BazelDepCompletionContributor : CompletionContributor() {
  init {
    extend(
      CompletionType.BASIC,
      psiElement()
        .withLanguage(StarlarkLanguage)
        .inside(StarlarkStringLiteralExpression::class.java)
        .inside(StarlarkCallExpression::class.java),
      BazelDepCompletionProvider(),
    )
  }
}

internal class BazelDepCompletionProvider : CompletionProvider<CompletionParameters>() {
  override fun addCompletions(
    parameters: CompletionParameters,
    context: ProcessingContext,
    result: CompletionResultSet,
  ) {
    val stringLiteral = parameters.position.parentOfType<StarlarkStringLiteralExpression>() ?: return
    val callExpression = stringLiteral.parentOfType<StarlarkCallExpression>() ?: return
    if (callExpression.calledFunctionName != "bazel_dep") return

    val project = parameters.editor.project ?: return
    val registryService = BazelModuleRegistryService.getInstance(project)
    result.restartCompletionWhenNothingMatches()

    val argumentName = stringLiteral.keywordArgumentByValue?.name ?: return

    runBlockingCancellable {
      when (argumentName) {
        "name" -> {
          val names = registryService.getModuleNames()
          names.forEach { name ->
            result.addElement(getCompletionLookupElement(name, PlatformIcons.PACKAGE_ICON, 1.0))
          }
        }
        "version" -> {
          val moduleName = callExpression.nameArgumentValue ?: return@runBlockingCancellable
          val versions = registryService.getModuleVersions(moduleName)
          result.addAllElements(
            versions.mapIndexed { index, v ->
              getCompletionLookupElement(v, PlatformIcons.PROPERTY_ICON, (-index).toDouble())
            },
          )
        }
      }
    }
  }
}
