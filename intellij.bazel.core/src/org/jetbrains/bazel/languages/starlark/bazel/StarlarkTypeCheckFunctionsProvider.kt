package org.jetbrains.bazel.languages.starlark.bazel

import com.intellij.openapi.project.Project

internal class StarlarkTypeCheckFunctionsProvider : StarlarkGlobalFunctionProvider {

  private val functionsByName = StarlarkTypeCheckFunctions.all.groupBy { it.name }

  override fun functions(project: Project): List<BazelGlobalFunction> = StarlarkTypeCheckFunctions.all

  override fun functions(project: Project, name: String): List<BazelGlobalFunction> = functionsByName[name].orEmpty()
}
