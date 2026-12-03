package org.jetbrains.bazel.languages.starlark.psi.ext

import com.intellij.psi.PsiElement
import com.intellij.psi.util.elementType
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.parser.generated.StarlarkTokenTypes
import org.jetbrains.bazel.languages.starlark.psi.StarlarkAssignmentStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFunctionDeclaration
import org.jetbrains.bazel.languages.starlark.psi.StarlarkKeywordArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkNamedElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkNamedLoadValue
import org.jetbrains.bazel.languages.starlark.psi.StarlarkParameter
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeAliasStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeDeclaration
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeDeclarationStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeParameter


@get:ApiStatus.Internal
val PsiElement.referenceByIdentifier: StarlarkReferenceExpression?
  get() = if (elementType == StarlarkTokenTypes.IDENTIFIER) parent as? StarlarkReferenceExpression else null

@get:ApiStatus.Internal
val StarlarkKeywordArgumentExpression.identifier: PsiElement
  get() = checkNotNull(node.findChildByType(StarlarkTokenTypes.IDENTIFIER)).psi

@get:ApiStatus.Internal
val StarlarkReferenceExpression.identifier: PsiElement?
  get() = node.findChildByType(StarlarkTokenTypes.IDENTIFIER)?.psi

@get:ApiStatus.Internal
val StarlarkReferenceExpression.isQualified: Boolean
  get() = node.findChildByType(StarlarkTokenTypes.DOT) != null

@get:ApiStatus.Internal
val StarlarkReferenceExpression.qualifier: StarlarkExpression?
  get() = if (isQualified) firstChild as? StarlarkExpression else null

@get:ApiStatus.Internal
val StarlarkReferenceExpression.referenceByQualifier: StarlarkReferenceExpression?
  get() = parent as? StarlarkReferenceExpression

@get:ApiStatus.Internal
val StarlarkExpression.simpleName: String?
  get() = (this as? StarlarkReferenceExpression)?.takeIf { !it.isQualified }?.name

/**
 * A name that Bazel binds as a value. With [includeTypeAliases], a type alias also counts as a value.
 */
@ApiStatus.Internal
fun StarlarkElement.isValueName(
  includeTypeAliases: Boolean
): Boolean = this !is StarlarkTypeDeclaration || includeTypeAliases && this is StarlarkTypeAliasStatement

@ApiStatus.Internal
fun StarlarkExpression.refersToSame(other: StarlarkExpression): Boolean {
  val resolved = reference?.resolve()
  val otherResolved = other.reference?.resolve()
  if (resolved != null && otherResolved != null) return resolved == otherResolved

  val name = simpleName ?: return false
  val otherName = other.simpleName ?: return false
  return name == otherName
}

/**
 * True for an element at the file level, outside a function or a compound statement.
 * A call is top-level when its statement is. A reference is top-level when a top-level
 * assignment or a declaration `x: T` binds it.
 */
@get:ApiStatus.Internal
val StarlarkElement.isTopLevel: Boolean
  get() = when (this) {
    is StarlarkReferenceExpression -> bindingSite.let {
      (it is StarlarkAssignmentStatement || it is StarlarkTypeDeclarationStatement) && it.isTopLevel
    }
    is StarlarkCallExpression -> (parent as? StarlarkStatement)?.isTopLevel == true
    else -> parent is StarlarkFile
  }

@get:ApiStatus.Internal
val StarlarkNamedElement.isFilePrivate: Boolean
  get() = name?.startsWith("_") == true

@Suppress("HardCodedStringLiteral")
@get:ApiStatus.Internal
val StarlarkNamedElement.presentableKind: String?
  get() = when (this) {
    is StarlarkNamedLoadValue -> "load value"
    is StarlarkFunctionDeclaration -> "function"
    is StarlarkReferenceExpression -> "variable"
    is StarlarkParameter -> "parameter"
    is StarlarkTypeAliasStatement -> "type alias"
    is StarlarkTypeParameter -> "type parameter"
    else -> null
  }
