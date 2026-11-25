package org.jetbrains.bazel.languages.starlark.psi.statements

import com.intellij.psi.PsiElement
import com.intellij.util.Processor
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeAnnotation
import org.jetbrains.bazel.languages.starlark.psi.boundNames
import org.jetbrains.bazel.languages.starlark.psi.expressions.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.isBinding

/** A statement that binds the names on its left side: `x = v` or `x: T`. */
@ApiStatus.Internal
interface StarlarkBindingStatement : StarlarkElement {

  fun leftHandSide(): PsiElement?

  fun check(processor: Processor<StarlarkElement>): Boolean = leftHandSide()
    ?.boundNames()
    .orEmpty()
    .all { processor.process(it) }

  fun isTopLevel(): Boolean = parent is StarlarkFile

  fun getBoundName(): StarlarkReferenceExpression? = (leftHandSide() as? StarlarkReferenceExpression)?.takeIf { it.isBinding() }

  fun getTypeAnnotation(): StarlarkTypeAnnotation?
}
