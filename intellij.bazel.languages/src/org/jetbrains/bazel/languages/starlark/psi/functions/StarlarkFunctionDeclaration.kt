package org.jetbrains.bazel.languages.starlark.psi.functions

import com.intellij.lang.ASTNode
import com.intellij.psi.search.SearchScope
import com.intellij.util.PlatformIcons
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElementVisitor
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.StarlarkNamedElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeAnnotation
import org.jetbrains.bazel.languages.starlark.psi.statements.StarlarkStatementList
import org.jetbrains.bazel.languages.starlark.starlarkProjectScope
import javax.swing.Icon

@ApiStatus.Internal
class StarlarkFunctionDeclaration(node: ASTNode) :
  StarlarkNamedElement(node),
  StarlarkCallable {
  override fun acceptVisitor(visitor: StarlarkElementVisitor) = visitor.visitFunctionDeclaration(this)

  override fun getIcon(flags: Int): Icon? = PlatformIcons.FUNCTION_ICON

  override fun getUseScope(): SearchScope = when {
    isTopLevel() && !isFilePrivate() -> project.starlarkProjectScope()
    else -> super.getUseScope()
  }

  fun isTopLevel(): Boolean = parent is StarlarkFile

  override fun getNamedParameters(): List<StarlarkParameter> =
    getParameters().filter { it is StarlarkMandatoryParameter || it is StarlarkOptionalParameter }

  override fun getParameters(): List<StarlarkParameter> = findChildByClass(StarlarkParameterList::class.java)?.getParameters().orEmpty()

  fun getReturnTypeAnnotation(): StarlarkTypeAnnotation? = findChildByClass(StarlarkTypeAnnotation::class.java)

  fun getTypeParameterList(): StarlarkTypeParameterList? = findChildByClass(StarlarkTypeParameterList::class.java)

  fun getTypeParameters(): List<StarlarkTypeParameter> = getTypeParameterList()?.getTypeParameters().orEmpty()

  fun getStatementList(): StarlarkStatementList = findChildByClass(StarlarkStatementList::class.java)!!

  private fun isFilePrivate() = name?.startsWith("_") == true
}
