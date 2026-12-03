package org.jetbrains.bazel.languages.starlark.completion

import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionProvider
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.completion.InsertHandler
import com.intellij.codeInsight.completion.InsertionContext
import com.intellij.codeInsight.completion.PrioritizedLookupElement
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.patterns.PlatformPatterns.psiElement
import com.intellij.psi.util.parentOfType
import com.intellij.util.PlatformIcons
import com.intellij.util.ProcessingContext
import org.jetbrains.bazel.languages.bazelrc.completion.letIf
import org.jetbrains.bazel.languages.starlark.bazel.BazelGlobalFunction
import org.jetbrains.bazel.languages.starlark.bazel.BazelGlobalFunctionParameter
import org.jetbrains.bazel.languages.starlark.bazel.BazelGlobalFunctions
import org.jetbrains.bazel.languages.starlark.bazel.hasNameOrAlias
import org.jetbrains.bazel.languages.starlark.completion.lookups.StarlarkNamedLookupElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkPositionalArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.keywordArgumentNames

internal class StarlarkArgumentCompletionContributor : CompletionContributor() {
  init {
    extend(
      CompletionType.BASIC,
      psiElement().withParents(StarlarkReferenceExpression::class.java, StarlarkPositionalArgumentExpression::class.java),
      StarlarkArgumentCompletionProvider,
    )
  }
}

private object StarlarkArgumentCompletionProvider : CompletionProvider<CompletionParameters>() {

  override fun addCompletions(
    parameters: CompletionParameters,
    context: ProcessingContext,
    result: CompletionResultSet,
  ) {
    val starlarkCallExpression = parameters.position.parentOfType<StarlarkCallExpression>() ?: return
    val globalFunction = BazelGlobalFunctions.by(starlarkCallExpression)

    if (globalFunction != null) {
      val argumentNames = starlarkCallExpression.keywordArgumentNames
      addCompletionForGlobalFunction(result, globalFunction, argumentNames)
    } else {
      val argument = parameters.position.parentOfType<StarlarkPositionalArgumentExpression>() ?: return
      val reference = argument.reference ?: return
      reference.variants
        .filterIsInstance<StarlarkNamedLookupElement>()
        .forEach { result.addElement(it) }
    }
  }

  private fun addCompletionForGlobalFunction(
    result: CompletionResultSet,
    function: BazelGlobalFunction,
    argumentList: Set<String>,
  ) {
    val filtered = function.params.filter { param ->
      argumentList.none { param.hasNameOrAlias(it) }
    }

    filtered.forEach {
      result.addElement(PrioritizedLookupElement.withPriority(argumentLookupElement(it), 1.0))
    }
  }

  private class ArgumentInsertHandler<T : LookupElement>(val default: String) : InsertHandler<T> {
    override fun handleInsert(context: InsertionContext, item: T) {
      val editor = context.editor
      val document = editor.document
      if (default == "\'\'" || default == "\"\"" || default == "[]" || default == "{}") {
        document.insertString(context.tailOffset, " = $default,")
        editor.caretModel.moveToOffset(context.tailOffset - 2)
      } else {
        document.insertString(context.tailOffset, " = ,")
        editor.caretModel.moveToOffset(context.tailOffset - 1)
      }
    }
  }

  private fun argumentLookupElement(arg: BazelGlobalFunctionParameter): LookupElement =
    LookupElementBuilder
      .create(arg.name)
      .withIcon(PlatformIcons.PARAMETER_ICON)
      .letIf(arg.named) {
        it.withInsertHandler(ArgumentInsertHandler(arg.defaultValue ?: ""))
      }
}
