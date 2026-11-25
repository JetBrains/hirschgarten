package org.jetbrains.bazel.languages.starlark.psi.statements

import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.StarlarkUtils.nearestRelevantChildAfter
import org.jetbrains.bazel.languages.starlark.parser.generated.StarlarkTokenTypes
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElementVisitor
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.StarlarkNamedElement
import org.jetbrains.bazel.languages.starlark.psi.functions.StarlarkTypeParameterList

/** A type alias: `type Name[T] = TypeExpr`. */
@ApiStatus.Internal
class StarlarkTypeAliasStatement(node: ASTNode) : StarlarkNamedElement(node) {
  override fun acceptVisitor(visitor: StarlarkElementVisitor) = visitor.visitTypeAliasStatement(this)

  fun getTypeParameterList(): StarlarkTypeParameterList? = findChildByClass(StarlarkTypeParameterList::class.java)

  fun isTopLevel(): Boolean = parent is StarlarkFile

  fun getTypeExpression(): PsiElement? = nearestRelevantChildAfter(this, StarlarkTokenTypes.EQ)
}
