package org.jetbrains.bazel.languages.starlark.completion

import com.intellij.codeInsight.AutoPopupController
import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionProvider
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.completion.InsertHandler
import com.intellij.codeInsight.completion.InsertionContext
import com.intellij.codeInsight.completion.util.ParenthesesInsertHandler
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.patterns.PatternCondition
import com.intellij.patterns.PlatformPatterns.psiComment
import com.intellij.patterns.PlatformPatterns.psiElement
import com.intellij.psi.PsiElement
import com.intellij.util.PlatformIcons
import com.intellij.util.ProcessingContext
import org.jetbrains.bazel.languages.starlark.StarlarkLanguage
import org.jetbrains.bazel.languages.starlark.bazel.BazelGlobalFunction
import org.jetbrains.bazel.languages.starlark.bazel.BazelGlobalFunctions
import org.jetbrains.bazel.languages.starlark.parser.generated.StarlarkTokenTypes
import org.jetbrains.bazel.languages.starlark.psi.expressions.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.expressions.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.isBinding
import org.jetbrains.bazel.languages.starlark.psi.statements.StarlarkExpressionStatement

internal class BazelGlobalFunctionCompletionContributor : CompletionContributor() {
  init {
    extend(CompletionType.BASIC, globalFunctionCompletionElement(), BazelFunctionCompletionProvider())
  }

  private fun globalFunctionCompletionElement() =
    psiElement()
      .withLanguage(StarlarkLanguage)
      .withParent(StarlarkReferenceExpression::class.java)
      .andNot(psiElement().withParent(psiElement(StarlarkReferenceExpression::class.java).with(bindingCondition)))
      .andNot(psiComment())
      .andNot(psiElement().afterLeaf(psiElement(StarlarkTokenTypes.DOT)))
}

// A new name in a target position is no call of a global function.
private val bindingCondition =
  object : PatternCondition<StarlarkReferenceExpression>("isBinding") {
    override fun accepts(reference: StarlarkReferenceExpression, context: ProcessingContext): Boolean = reference.isBinding()
  }

private class BazelFunctionCompletionProvider : CompletionProvider<CompletionParameters>() {

  override fun addCompletions(
    parameters: CompletionParameters,
    context: ProcessingContext,
    result: CompletionResultSet,
  ) {
    if (parameters.isInStatementPosition()) {
      getFunctions(parameters.position).forEach { result.addElement(functionLookupElement(it)) }
      return
    }
    getFunctions(parameters.position)
      .filter { it.returnType != null }
      .forEach { result.addElement(functionLookupElement(it)) }
  }

  private fun CompletionParameters.isInStatementPosition(): Boolean =
    when (val grandParent = position.parent?.parent) {
      is StarlarkExpressionStatement -> true
      is StarlarkCallExpression -> grandParent.parent is StarlarkExpressionStatement
      else -> false
    }

  private fun getFunctions(at: PsiElement) = BazelGlobalFunctions
    .all(at)
    .values

  private fun functionLookupElement(function: BazelGlobalFunction): LookupElement =
    LookupElementBuilder
      .create(function.name)
      .withInsertHandler(insertHandlerFor(function))
      .withIcon(PlatformIcons.FUNCTION_ICON)

  private fun insertHandlerFor(
    function: BazelGlobalFunction,
  ): InsertHandler<LookupElement> = when (function.name) {
    in LIST_LITERAL_COMPLETION_FUNCTIONS -> ListLiteralArgumentInsertHandler
    else -> ParenthesesInsertHandler.WITH_PARAMETERS
  }

  private companion object {

    private val LIST_LITERAL_COMPLETION_FUNCTIONS = setOf("glob", "exports_files", "licenses")
  }
}

private object ListLiteralArgumentInsertHandler : InsertHandler<LookupElement> {

  override fun handleInsert(context: InsertionContext, item: LookupElement) {
    val editor = context.editor
    val document = editor.document
    // Completion may be re-invoked over an existing call, where the parentheses are already present.
    // In that case place the caret inside them rather than inserting a second, broken `([""])`.
    if (document.charsSequence.getOrNull(context.tailOffset) == '(') {
      editor.caretModel.moveToOffset(context.tailOffset + 1)
    } else {
      document.insertString(context.tailOffset, "([\"\"])")
      editor.caretModel.moveToOffset(context.tailOffset - 3)
    }
    AutoPopupController.getInstance(context.project).scheduleAutoPopup(editor)
  }
}
