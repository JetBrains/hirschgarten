package org.jetbrains.bazel.languages.starlark.rename

import com.intellij.lang.ASTNode
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.impl.PsiFileFactoryImpl
import com.intellij.psi.util.childrenOfType
import com.intellij.testFramework.LightVirtualFile
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.StarlarkFileType
import org.jetbrains.bazel.languages.starlark.StarlarkLanguage
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkExpressionStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkKeywordArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.arguments
import org.jetbrains.bazel.languages.starlark.psi.ext.identifier

private const val DUMMY_FILENAME = "dummy.bzl"

@ApiStatus.Internal
class StarlarkElementGenerator(val project: Project) {
  fun createTokenType(tokenString: String): ASTNode = createDummyFile(tokenString).node.firstChildNode

  fun createNameIdentifier(name: String): ASTNode =
    (createExpression(name) as? StarlarkReferenceExpression)?.identifier?.node
    ?: error("Expected elementType to be IDENTIFIER while creating dummy file")

  fun createStringLiteral(contents: String): ASTNode = createStringLiteralExpression(contents).firstChildNode

  fun createStringLiteralExpression(contents: String): ASTNode =
    (createExpression("\"$contents\"") as? StarlarkStringLiteralExpression)?.node
    ?: error("Expected elementType to be STRING_LITERAL_EXPRESSION")

  /**
   * You want to be passing contents sort of in the form
   *     `deps = [],`
   */
  fun createKeywordArgument(contents: String): ASTNode =
    ((createExpression("dummy($contents)") as? StarlarkCallExpression)?.arguments?.firstOrNull() as? StarlarkKeywordArgumentExpression)?.node
    ?: error("Expected elementType to be KEYWORD_ARGUMENT_EXPRESSION")

  fun createAllowEmptyArgument(): ASTNode = createKeywordArgument("allow_empty = True")

  private fun createExpression(contents: String): StarlarkExpression? =
    createDummyFile(contents).childrenOfType<StarlarkExpressionStatement>().firstOrNull()?.expression

  private fun createDummyFile(contents: String): PsiFile {
    val factory = PsiFileFactory.getInstance(project)
    val virtualFile = LightVirtualFile(DUMMY_FILENAME, StarlarkFileType, contents)
    val psiFile = (factory as PsiFileFactoryImpl).trySetupPsiForFile(virtualFile, StarlarkLanguage, false, true)
    return psiFile ?: error("Failed to create dummy file")
  }
}
