package org.jetbrains.bazel.languages.starlark.bazel

/** The builtin functions `cast` and `isinstance` of typed Starlark. */
internal object StarlarkTypeCheckFunctions {

  private const val TYPE_PARAM_NAME = "type"

  fun indexOfTypeParamOrNull(func: BazelGlobalFunction): Int? {
    if (func !in all) return null
    return func.params
      .indexOfFirst { it.name == TYPE_PARAM_NAME }
      .takeIf { it >= 0 }
  }

  val cast = BazelGlobalFunction(
    name = "cast",
    doc = null,
    environment = listOf(Environment.BZL),
    returnType = "T",
    params = listOf(
      BazelGlobalFunctionParameter(
        name = TYPE_PARAM_NAME,
        doc = null,
        defaultValue = null,
        named = false,
        positional = true,
        required = true,
        aliases = emptyList(),
      ),
      BazelGlobalFunctionParameter(
        name = "value",
        doc = null,
        defaultValue = null,
        named = false,
        positional = true,
        required = true,
        aliases = emptyList(),
      ),
    ),
  )
  val isinstance = BazelGlobalFunction(
    name = "isinstance",
    doc = null,
    environment = listOf(Environment.BZL),
    returnType = "bool",
    params = listOf(
      BazelGlobalFunctionParameter(
        name = "value",
        doc = null,
        defaultValue = null,
        named = false,
        positional = true,
        required = true,
        aliases = emptyList(),
      ),
      BazelGlobalFunctionParameter(
        name = TYPE_PARAM_NAME,
        doc = null,
        defaultValue = null,
        named = false,
        positional = true,
        required = true,
        aliases = emptyList(),
      ),
    ),
  )

  val all: List<BazelGlobalFunction> = listOf(cast, isinstance)
  val allNames: Set<String> = all.mapTo(mutableSetOf()) { it.name }
}
