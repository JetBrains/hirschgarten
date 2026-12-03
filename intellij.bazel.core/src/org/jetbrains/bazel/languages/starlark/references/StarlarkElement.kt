package org.jetbrains.bazel.languages.starlark.references

import org.jetbrains.bazel.languages.starlark.psi.StarlarkElement
import org.jetbrains.bazel.languages.starlark.psi.ext.isValueName
import org.jetbrains.bazel.languages.starlark.psi.ext.visibleBindings
import org.jetbrains.bazel.languages.starlark.types.isStarlarkTypeAliasValue
import org.jetbrains.bazel.languages.starlark.utils.isInTypeExpression

/** The bindings that this element can refer to. A name outside a type expression sees only value names. */
internal val StarlarkElement.referableBindings: Sequence<StarlarkElement>
  get() {
    if (isInTypeExpression()) return visibleBindings
    val typeAliasIsValue = project.isStarlarkTypeAliasValue()
    return visibleBindings.filter { it.isValueName(includeTypeAliases = typeAliasIsValue) }
  }
