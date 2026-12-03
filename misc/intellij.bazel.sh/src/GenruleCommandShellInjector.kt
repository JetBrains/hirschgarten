package org.jetbrains.bazel.sh

import com.intellij.lang.injection.MultiHostInjector
import com.intellij.lang.injection.MultiHostRegistrar
import com.intellij.psi.PsiElement
import com.intellij.psi.util.elementType
import com.intellij.sh.ShLanguage
import org.jetbrains.bazel.languages.starlark.parser.generated.StarlarkTokenTypes
import org.jetbrains.bazel.languages.starlark.psi.StarlarkBinaryExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkListLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkParenthesizedExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkPositionalArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTupleExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.arguments
import org.jetbrains.bazel.languages.starlark.psi.ext.calledFunctionName
import org.jetbrains.bazel.languages.starlark.psi.ext.keywordArgumentByValue
import org.jetbrains.bazel.languages.starlark.psi.ext.ownerCall
import org.jetbrains.bazel.languages.starlark.psi.ext.qualifier
import org.jetbrains.bazel.languages.starlark.psi.ext.stringContentsOffset

/**
 * Injects the Shell Script language (provided by the bundled Shell Script plugin) into the `cmd` and `cmd_bash`
 * arguments of `genrule` calls, so that these get shell highlighting, completion, inspections and ShellCheck.
 * If the Shell Script plugin is not available, nothing is injected.
 *
 * The argument value can be a string literal, a `+` concatenation, a `"sep".join([...])` call on a list literal or
 * parentheses around any of these, nested arbitrarily. All string literals reachable this way end up in a single
 * injected file, in source order. Other expressions are represented by a [MISSING_VALUE] placeholder.
 */
internal class GenruleCommandShellInjector : MultiHostInjector {
  override fun elementsToInjectIn(): List<Class<out PsiElement>> =
    listOf(
      StarlarkStringLiteralExpression::class.java,
      StarlarkBinaryExpression::class.java,
      StarlarkParenthesizedExpression::class.java,
      StarlarkCallExpression::class.java,
    )

  override fun getLanguagesToInject(registrar: MultiHostRegistrar, context: PsiElement) {
    // Injection happens once per argument value, from its outermost expression. Nested parts are skipped.
    if (context !is StarlarkExpression || !isStringExpressionPart(context) || isStringExpressionPart(context.parent)) return
    if (!isGenruleCommand(context)) return
    val parts = mutableListOf<Part>()
    collectParts(context, parts)
    val places = mutableListOf<Place>()
    val pendingText = StringBuilder()
    for (part in parts) {
      when (part) {
        is Part.Literal -> {
          places += Place(pendingText.toString(), part.host)
          pendingText.clear()
        }

        is Part.Text -> pendingText.append(part.text)
      }
    }
    if (places.isEmpty()) return
    val injection = registrar.startInjecting(ShLanguage.INSTANCE)
    places.forEachIndexed { index, place ->
      val suffix = if (index == places.lastIndex) pendingText.toString() else ""
      injection.addPlace(place.prefix.ifEmpty { null }, suffix.ifEmpty { null }, place.host, place.host.stringContentsOffset)
    }
    injection.doneInjecting()
  }

  /** A piece of the command: either a string literal to inject into or fixed text (a join separator or a placeholder). */
  private sealed interface Part {
    class Literal(val host: StarlarkStringLiteralExpression) : Part

    class Text(val text: String) : Part
  }

  /** A string literal to inject into, preceded by the fixed text between it and the previous literal. */
  private class Place(val prefix: String, val host: StarlarkStringLiteralExpression)

  /** Whether [element] can be a part of a string expression, see the class documentation. */
  private fun isStringExpressionPart(element: PsiElement?): Boolean =
    when (element) {
      is StarlarkStringLiteralExpression -> true
      is StarlarkBinaryExpression -> element.operator.elementType == StarlarkTokenTypes.PLUS
      is StarlarkParenthesizedExpression -> element.expression !is StarlarkTupleExpression
      is StarlarkCallExpression -> joinSeparator(element) != null
      else -> false
    }

  /** Collects the parts of a string expression in source order. */
  private fun collectParts(element: StarlarkExpression, parts: MutableList<Part>) {
    if (!isStringExpressionPart(element)) {
      addPlaceholder(parts)
      return
    }
    when (element) {
      is StarlarkStringLiteralExpression -> parts += Part.Literal(element)
      is StarlarkBinaryExpression -> element.expressionList.forEach { collectParts(it, parts) }
      is StarlarkParenthesizedExpression -> element.expression?.let { collectParts(it, parts) } ?: addPlaceholder(parts)
      is StarlarkCallExpression -> collectJoinParts(element, parts)
    }
  }

  /** `"sep".join([a, b, ...])` contributes the parts of its elements, separated by the value of the separator. */
  private fun collectJoinParts(call: StarlarkCallExpression, parts: MutableList<Part>) {
    val separator = joinSeparator(call)
    val list = (call.arguments.singleOrNull() as? StarlarkPositionalArgumentExpression)?.expression as? StarlarkListLiteralExpression
    if (separator == null || list == null) {
      addPlaceholder(parts)
      return
    }
    val separatorText = decodedValue(separator)
    list.elements.forEachIndexed { index, element ->
      if (index > 0) parts += Part.Text(separatorText)
      collectParts(element, parts)
    }
  }

  private fun addPlaceholder(parts: MutableList<Part>) {
    // Consecutive non-literal parts are represented by a single placeholder.
    val last = parts.lastOrNull()
    if (last is Part.Text && last.text == MISSING_VALUE) return
    parts += Part.Text(MISSING_VALUE)
  }

  /** If [call] has the form `"sep".join(...)`, returns the separator literal. */
  private fun joinSeparator(call: StarlarkCallExpression): StarlarkStringLiteralExpression? {
    val callee = call.callee as? StarlarkReferenceExpression ?: return null
    if (callee.name != JOIN_METHOD) return null
    return callee.qualifier as? StarlarkStringLiteralExpression
  }

  private fun decodedValue(literal: StarlarkStringLiteralExpression): String {
    val decoded = StringBuilder()
    literal.createLiteralTextEscaper().decode(literal.stringContentsOffset, decoded)
    return decoded.toString()
  }

  private fun isGenruleCommand(value: StarlarkExpression): Boolean {
    val argument = value.keywordArgumentByValue ?: return false
    return argument.name in SHELL_COMMAND_ARGUMENTS && argument.ownerCall?.calledFunctionName in GENRULE_FUNCTIONS
  }
}

private const val MISSING_VALUE = "missing_value"
private const val JOIN_METHOD = "join"
private val SHELL_COMMAND_ARGUMENTS = setOf("cmd", "cmd_bash")
private val GENRULE_FUNCTIONS = setOf("genrule", "native.genrule")
