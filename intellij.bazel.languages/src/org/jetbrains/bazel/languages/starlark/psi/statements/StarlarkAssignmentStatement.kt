package org.jetbrains.bazel.languages.starlark.psi.statements

import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import com.intellij.psi.tree.IElementType
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.parser.generated.StarlarkTokenTypes
import org.jetbrains.bazel.languages.starlark.psi.StarlarkBaseElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElementVisitor
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeAnnotation

@ApiStatus.Internal
class StarlarkAssignmentStatement(node: ASTNode) : StarlarkBaseElement(node), StarlarkAssigningStatement, StarlarkBindingStatement {
  override fun acceptVisitor(visitor: StarlarkElementVisitor) = visitor.visitAssignmentStatement(this)

  override fun getName(): String? = getBoundName()?.name ?: super.getName()

  override fun operator(): IElementType = StarlarkTokenTypes.EQ

  override fun leftHandSide(): PsiElement? = super.leftHandSide()

  override fun getTypeAnnotation(): StarlarkTypeAnnotation? = findChildByClass(StarlarkTypeAnnotation::class.java)
}
