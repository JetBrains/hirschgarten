package org.jetbrains.bazel.languages.starlark.psi.impl

import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import com.intellij.psi.util.startOffset
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.parser.generated.StarlarkTokenTypes
import org.jetbrains.bazel.languages.starlark.psi.StarlarkNamedElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.isBinding
import org.jetbrains.bazel.languages.starlark.rename.StarlarkElementGenerator

@ApiStatus.Internal
abstract class StarlarkNamedElementImpl(node: ASTNode) : StarlarkElementImpl(node), StarlarkNamedElement {
  override fun getName(): String? = findChildByType<PsiElement>(StarlarkTokenTypes.IDENTIFIER)?.text

  override fun setName(name: String): PsiElement {
    val oldNode = nameIdentifier?.node ?: return this
    node.replaceChild(oldNode, StarlarkElementGenerator(project).createNameIdentifier(name))
    return this
  }

  override fun getNameIdentifier(): PsiElement? {
    if (this is StarlarkReferenceExpression && !isBinding) return null
    return findChildByType(StarlarkTokenTypes.IDENTIFIER)
  }

  override fun getTextOffset(): Int = nameIdentifier?.startOffset ?: super.getTextOffset()
}
