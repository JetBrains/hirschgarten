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
  private val readOnlyMethods: Set<String> = emptySet(),
) {
  LIST(
    "list",
    mutatingMethods = setOf("append", "clear", "extend", "insert", "pop", "remove"),
    readOnlyMethods = setOf("index"),
  ),

  DICT(
    "dict",
    mutatingMethods = setOf("clear", "pop", "popitem", "setdefault", "update"),
    readOnlyMethods = setOf("get", "items", "keys", "values"),
  ),

  TUPLE("tuple"),

  STRING(
    "string",
    readOnlyMethods = setOf(
      "capitalize", "count", "elems", "endswith", "find", "format", "index", "isalnum", "isalpha", "isdigit", "islower",
      "isspace", "istitle", "isupper", "join", "lower", "lstrip", "partition", "removeprefix", "removesuffix", "replace",
      "rfind", "rindex", "rpartition", "rsplit", "rstrip", "split", "splitlines", "startswith", "strip", "title", "upper",
    ),
  ),

  INT("int"),
  FLOAT("float"),
  BOOL("bool"),
  NONE("NoneType");

  fun isMutatedBy(methodName: String): Boolean = methodName in mutatingMethods

  fun hasMethod(methodName: String): Boolean = methodName in readOnlyMethods || methodName in mutatingMethods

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
