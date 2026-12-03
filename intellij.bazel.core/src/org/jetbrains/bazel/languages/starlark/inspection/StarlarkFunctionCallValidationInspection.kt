package org.jetbrains.bazel.languages.starlark.inspection

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.commons.constants.Constants
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.languages.starlark.StarlarkFileType
import org.jetbrains.bazel.languages.starlark.bazel.Environment
import org.jetbrains.bazel.languages.starlark.psi.StarlarkArgument
import org.jetbrains.bazel.languages.starlark.psi.StarlarkPositionalArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElementVisitor
import org.jetbrains.bazel.languages.starlark.psi.StarlarkKeywordArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStarArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.arguments
import org.jetbrains.bazel.languages.starlark.psi.ext.calledFunctionName
import org.jetbrains.bazel.languages.starlark.psi.ext.identifier
import org.jetbrains.bazel.languages.starlark.utils.StarlarkCallableFunctionInfoProvider
import org.jetbrains.bazel.languages.starlark.utils.StarlarkFuncParam
import org.jetbrains.bazel.languages.starlark.utils.StarlarkFunctionInfoProvider
import org.jetbrains.bazel.languages.starlark.utils.StarlarkGlobalFunctionInfoProvider
import org.jetbrains.bazel.languages.starlark.utils.hasNameOrAlias


@ApiStatus.Internal
class StarlarkFunctionCallValidationInspection : LocalInspectionTool() {
  override fun isAvailableForFile(file: PsiFile): Boolean = file.fileType is StarlarkFileType

  override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor = CallArgumentValidationVisitor(holder)

  private class CallArgumentValidationVisitor(private val holder: ProblemsHolder) : StarlarkElementVisitor() {
    private val signatureProviders: List<StarlarkFunctionInfoProvider> = listOf(
      StarlarkGlobalFunctionInfoProvider(),
      StarlarkCallableFunctionInfoProvider(),
    )

    override fun visitCallExpression(node: StarlarkCallExpression) {
      val arguments = node.arguments
      validateOrder(arguments)
      val resolved = signatureProviders.firstNotNullOfOrNull { it.resolve(node) } ?: return
      if (!validateEnvironment(node, resolved.allowedEnvironments)) return
      validateAgainstSignature(node, arguments, resolved.params)
      checkDependencyOverrideResolution(node)
    }

    private fun validateEnvironment(call: StarlarkCallExpression, allowedEnvironments: Set<Environment>?): Boolean {
      if (allowedEnvironments == null) return true

      val currentEnvironment = when (val fileName = call.containingFile.name) {
        Constants.MODULE_BAZEL_FILE_NAME -> Environment.MODULE
        in Constants.BUILD_FILE_NAMES -> Environment.BUILD
        in Constants.WORKSPACE_FILE_NAMES -> Environment.BUILD
        "REPO.bazel" -> Environment.REPO
        "VENDOR.bazel" -> Environment.VENDOR
        else -> if (fileName.endsWith(".bzl")) Environment.BZL else null
      } ?: return true
      if (currentEnvironment in allowedEnvironments) return true

      holder.registerProblem(
        call.callee,
        StarlarkBundle.message(
          "inspection.description.call.not.available.in.environment",
          call.callee.text, currentEnvironment.name, allowedEnvironments.map { it.name }.sorted().joinToString(", "),
        )
      )
      return false
    }

    private fun checkDependencyOverrideResolution(call: StarlarkCallExpression) {
      val functionName = call.calledFunctionName ?: return
      if (functionName != "git_override" && functionName != "archive_override") return
      val reference = call.callee.reference ?: return
      if (reference.resolve() != null) return
      holder.registerProblem(
        call.callee,
        StarlarkBundle.message("inspection.description.call.override.missing.dep"),
      )
    }

    private fun validateOrder(arguments: List<StarlarkArgument>) {
      var seenKeyword = false
      var seenStar = false
      var seenKwStar = false

      for (arg in arguments) {
        when (arg) {
          is StarlarkPositionalArgumentExpression -> {
            if (seenKeyword || seenStar || seenKwStar) holder.registerProblem(arg, StarlarkBundle.message("inspection.description.call.positional.after.keyword.or.star"))
          }

          is StarlarkKeywordArgumentExpression -> {
            if (seenKwStar) holder.registerProblem(arg, StarlarkBundle.message("inspection.description.call.argument.after.kwargs"))
            seenKeyword = true
          }

          is StarlarkStarArgumentExpression -> {
            if (isKwStar(arg)) {
              if (seenKwStar) holder.registerProblem(arg, StarlarkBundle.message("inspection.description.call.multiple.kwargs.unpacking"))
              seenKwStar = true
            } else {
              if (seenKwStar) holder.registerProblem(arg, StarlarkBundle.message("inspection.description.call.star.after.kwargs"))
              seenStar = true
            }
          }
        }
      }
    }

    private fun validateAgainstSignature(
      call: StarlarkCallExpression,
      arguments: List<StarlarkArgument>,
      params: List<StarlarkFuncParam>,
    ) {
      val expectedParamIter = params.filter { it.positional }.listIterator()
      var expectedParam = expectedParamIter.nextOrNull()
      var onlyKeywordArgsExpected = false
      var hasUnknownPositional = false
      var hasUnknownKeywords = false
      var kwArgsFound = false

      val matchedArguments = linkedSetOf<String>()
      val keywordArguments = mutableSetOf<String>()
      val acceptsKwArgs = params.any { it.isKwArgs }

      for (arg in arguments) {
        when (arg) {
          is StarlarkKeywordArgumentExpression -> {
            val argName = arg.name ?: continue
            val matched = params.firstOrNull { it.hasNameOrAlias(argName) }
            val paramName = matched?.name ?: argName

            when {
              matched == null && !acceptsKwArgs ->
                holder.registerProblem(
                  arg.identifier,
                  StarlarkBundle.message("inspection.description.call.named.parameter.not.found", argName)
                )

              paramName in matchedArguments ->
                holder.registerProblem(
                  arg,
                  if (argName in keywordArguments) {
                    StarlarkBundle.message("inspection.description.call.duplicate.named.argument", argName)
                  } else {
                    StarlarkBundle.message("inspection.description.call.multiple.values.for.parameter", paramName)
                  },
                )

              matched != null && !matched.named ->
                holder.registerProblem(arg, StarlarkBundle.message("inspection.description.call.unnamed.arg.with.name", argName))

              else -> {
                matchedArguments.add(paramName)
                keywordArguments.add(argName)
                if (matched == null) kwArgsFound = true
              }
            }

            onlyKeywordArgsExpected = true
          }

          is StarlarkPositionalArgumentExpression -> {
            if (onlyKeywordArgsExpected) continue

            if (expectedParam == null) {
              holder.registerProblem(arg, StarlarkBundle.message("inspection.description.call.too.many.positional"))
              continue
            }

            matchedArguments.add(expectedParam.name)
            if (!expectedParam.isVarArgs) expectedParam = expectedParamIter.nextOrNull()
          }

          is StarlarkStarArgumentExpression -> {
            onlyKeywordArgsExpected = true
            if (isKwStar(arg)) hasUnknownKeywords = true else hasUnknownPositional = true
          }
        }
      }

      val missingArguments = mutableListOf<String>()
      for (param in params) {
        if (!param.required) continue
        if (param.name in matchedArguments) continue
        if (param.isKwArgs && kwArgsFound) continue
        if (param.positional && hasUnknownPositional) continue
        if (param.named && hasUnknownKeywords) continue

        missingArguments.add(param.name)
      }
      if (missingArguments.isNotEmpty()) {
        holder.registerProblem(
          call.callee, // only annotate the function name
          StarlarkBundle.message("inspection.description.call.missing.required.argument", missingArguments.joinToString(", ")),
        )
      }
    }

    private fun isKwStar(arg: StarlarkStarArgumentExpression): Boolean = arg.text.trimStart().startsWith("**")

    private fun <T> ListIterator<T>.nextOrNull(): T? = if (hasNext()) next() else null
  }
}
