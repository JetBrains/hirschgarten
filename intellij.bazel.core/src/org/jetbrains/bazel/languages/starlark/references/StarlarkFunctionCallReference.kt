package org.jetbrains.bazel.languages.starlark.references

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiReferenceBase
import com.intellij.util.Processor
import org.jetbrains.bazel.languages.starlark.completion.lookups.StarlarkLookupElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.bazel.nameArgumentValue
import org.jetbrains.bazel.languages.starlark.psi.ext.callByCallee
import org.jetbrains.bazel.languages.starlark.psi.ext.calledFunctionName
import org.jetbrains.bazel.languages.starlark.psi.ext.identifier
import org.jetbrains.bazel.languages.starlark.psi.ext.keywordArgument
import org.jetbrains.bazel.languages.starlark.psi.ext.stringContents
import org.jetbrains.bazel.languages.starlark.psi.ext.topLevelCalls
import org.jetbrains.bazel.languages.starlark.rename.StarlarkElementGenerator

private class BazelDepProcessor(private val lookingForModuleName: String) : Processor<StarlarkElement> {
  val result: MutableList<StarlarkElement> = mutableListOf()

  override fun process(element: StarlarkElement): Boolean {
    if (element !is StarlarkCallExpression) return true
    if (element.calledFunctionName != "bazel_dep") return true
    if (element.nameArgumentValue == lookingForModuleName) result.add(element)
    return true
  }
}

internal class StarlarkFunctionCallReference(element: StarlarkReferenceExpression, rangeInElement: TextRange) :
  PsiReferenceBase<StarlarkReferenceExpression>(element, rangeInElement, true) {
  override fun resolve(): PsiElement? {
    val element = myElement ?: return null
    val callExpression = element.callByCallee ?: return null
    when (val calledFunctionName = element.text) {
      "archive_override", "git_override" -> {
        val moduleNameValue = callExpression.keywordArgument("module_name")?.stringContents ?: return null
        val processor = BazelDepProcessor(moduleNameValue)
        val file = element.containingFile as? StarlarkFile ?: return null
        file.topLevelCalls.all(processor::process)
        return processor.result.firstOrNull()
      }

      else -> {
        val processor = StarlarkResolveProcessor(mutableListOf(), element, calledFunctionName)
        element.referableBindings.all(processor::process)
        return processor.result.firstOrNull()
      }
    }
  }

  override fun getVariants(): Array<StarlarkLookupElement> = emptyArray()

  override fun handleElementRename(name: String): PsiElement {
    val oldNode = myElement.identifier?.node ?: return myElement
    val newNode = StarlarkElementGenerator(myElement.project).createNameIdentifier(name)
    myElement.node.replaceChild(oldNode, newNode)
    return myElement
  }
}
