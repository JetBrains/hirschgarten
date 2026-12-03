@file:JvmName("StarlarkPsiImplUtil")

package org.jetbrains.bazel.languages.starlark.psi.impl

import com.intellij.navigation.ItemPresentation
import com.intellij.psi.ElementManipulators
import com.intellij.psi.LiteralTextEscaper
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiLanguageInjectionHost
import org.jetbrains.bazel.languages.BazelLanguagesIcons
import org.jetbrains.bazel.languages.starlark.elements.StarlarkTokenSets
import org.jetbrains.bazel.languages.starlark.psi.StarlarkAssignmentStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkComprehensionExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkForStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkOperation
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeDeclarationStatement
import org.jetbrains.bazel.languages.starlark.psi.ext.bazel.isRuleTarget
import org.jetbrains.bazel.languages.starlark.psi.ext.bazel.ruleTargetName
import org.jetbrains.bazel.languages.starlark.psi.ext.forClauses
import org.jetbrains.bazel.languages.starlark.psi.ext.keywordArgument
import org.jetbrains.bazel.languages.starlark.psi.ext.stringToken
import org.jetbrains.bazel.languages.starlark.psi.ext.target
import javax.swing.Icon

// The bodies of the `methods=` entries of Starlark.bnf

fun getTargets(assignment: StarlarkAssignmentStatement): List<StarlarkExpression> = listOf(assignment.leftHandSide)

fun getTargets(declaration: StarlarkTypeDeclarationStatement): List<StarlarkExpression> = listOf(declaration.expression)

fun getTargets(loop: StarlarkForStatement): List<StarlarkExpression> = listOfNotNull(loop.target)

fun getTargets(comprehension: StarlarkComprehensionExpression): List<StarlarkExpression> = comprehension.forClauses.mapNotNull { it.target }.toList()

fun getOperator(operation: StarlarkOperation): PsiElement =
  checkNotNull(operation.node.findChildByType(StarlarkTokenSets.OPERATORS)?.psi) { "No operator in $operation" }

fun getName(call: StarlarkCallExpression): String? = call.ruleTargetName

fun setName(call: StarlarkCallExpression, name: String): PsiElement {
  val literal = call.ruleTargetNameLiteral() ?: return call
  val range = ElementManipulators.getValueTextRange(literal)
  return ElementManipulators.getManipulator(literal).handleContentChange(literal, range, name) ?: call
}

fun getNameIdentifier(call: StarlarkCallExpression): PsiElement? = call.ruleTargetNameLiteral()

fun getTextOffset(call: StarlarkCallExpression): Int = call.ruleTargetNameLiteral()?.textOffset ?: call.node.startOffset

fun getPresentation(call: StarlarkCallExpression): ItemPresentation? = if (call.isRuleTarget) BazelTargetPresentation(call) else null


@Suppress("UNUSED_PARAMETER")
fun isValidHost(string: StarlarkStringLiteralExpression): Boolean = true

fun updateText(string: StarlarkStringLiteralExpression, text: String): PsiLanguageInjectionHost {
  string.stringToken.replaceWithText(text)
  return string
}

fun createLiteralTextEscaper(
  string: StarlarkStringLiteralExpression
): LiteralTextEscaper<out PsiLanguageInjectionHost> = StarlarkStringLiteralEscaper(string)

private fun StarlarkCallExpression.ruleTargetNameLiteral(): StarlarkStringLiteralExpression? =
  (keywordArgument("name")?.expression as? StarlarkStringLiteralExpression)?.takeIf { isRuleTarget }

private class BazelTargetPresentation(private val target: StarlarkCallExpression) : ItemPresentation {
  override fun getPresentableText(): String? = target.ruleTargetName

  override fun getIcon(unused: Boolean): Icon = BazelLanguagesIcons.bazel

  override fun getLocationString(): String? {
    val virtualFile = target.containingFile?.virtualFile ?: return null
    val basePath = target.project.basePath ?: return virtualFile.presentableUrl
    return virtualFile.path.removePrefix("$basePath/")
  }
}
