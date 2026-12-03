package org.jetbrains.bazel.languages.starlark.inspection

import org.jetbrains.bazel.languages.starlark.psi.StarlarkDictLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFalseLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFloatLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkIntegerLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkListLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkNoneLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkParenthesizedExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTrueLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTupleExpression

internal enum class StarlarkLiteralValueKind(
  val typeName: String,
  private val mutatingMethods: Set<String> = emptySet(),
) {
  LIST(
    "list",
    mutatingMethods = setOf("append", "clear", "extend", "insert", "pop", "remove"),
  ),

  DICT(
    "dict",
    mutatingMethods = setOf("clear", "pop", "popitem", "setdefault", "update"),
  ),

  TUPLE("tuple"),

  STRING("string"),

  INT("int"),
  FLOAT("float"),
  BOOL("bool"),
  NONE("NoneType");

  fun isMutatedBy(methodName: String): Boolean = methodName in mutatingMethods

  companion object {
    val KNOWN_MUTATING_METHODS: Set<String> = entries.flatMapTo(mutableSetOf()) { it.mutatingMethods }
  }
}

internal val StarlarkExpression.literalValueKind: StarlarkLiteralValueKind?
  get() = when (this) {
    is StarlarkListLiteralExpression -> StarlarkLiteralValueKind.LIST
    is StarlarkDictLiteralExpression -> StarlarkLiteralValueKind.DICT
    is StarlarkTupleExpression -> StarlarkLiteralValueKind.TUPLE
    is StarlarkStringLiteralExpression -> StarlarkLiteralValueKind.STRING
    is StarlarkIntegerLiteralExpression -> StarlarkLiteralValueKind.INT
    is StarlarkFloatLiteralExpression -> StarlarkLiteralValueKind.FLOAT
    is StarlarkTrueLiteralExpression, is StarlarkFalseLiteralExpression -> StarlarkLiteralValueKind.BOOL
    is StarlarkNoneLiteralExpression -> StarlarkLiteralValueKind.NONE
    is StarlarkParenthesizedExpression -> expression?.literalValueKind
    else -> null
  }
