package org.jetbrains.bazel.languages.starlark.inspection

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.languages.starlark.StarlarkFileType
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallable
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElementVisitor
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFunctionDeclaration
import org.jetbrains.bazel.languages.starlark.psi.StarlarkKeywordOnlyBoundary
import org.jetbrains.bazel.languages.starlark.psi.StarlarkKeywordVariadicParameter
import org.jetbrains.bazel.languages.starlark.psi.StarlarkLambdaExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkMandatoryParameter
import org.jetbrains.bazel.languages.starlark.psi.StarlarkOptionalParameter
import org.jetbrains.bazel.languages.starlark.psi.StarlarkParameter
import org.jetbrains.bazel.languages.starlark.psi.StarlarkVariadicParameter
import org.jetbrains.bazel.languages.starlark.psi.ext.signatureItems

@ApiStatus.Internal
class StarlarkFunctionParameterValidationInspection : LocalInspectionTool() {
  override fun isAvailableForFile(file: PsiFile): Boolean = file.fileType is StarlarkFileType

  override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor =
    ParameterValidationVisitor(holder)

  private class ParameterValidationVisitor(
    private val holder: ProblemsHolder,
  ) : StarlarkElementVisitor() {

    override fun visitFunctionDeclaration(node: StarlarkFunctionDeclaration) = validateCallable(node)

    override fun visitLambdaExpression(node: StarlarkLambdaExpression) = validateCallable(node)

    private fun validateCallable(callable: StarlarkCallable) {
      val signatureItems = callable.parameterList?.signatureItems ?: return
      if (signatureItems.isEmpty()) return

      val seenNames = mutableSetOf<String>()
      var state = ParameterState.BEFORE_OPTIONAL
      var boundarySeen = false

      for ((index, item) in signatureItems.withIndex()) {
        if (state == ParameterState.AFTER_KEYWORD_VARIADIC) {
          holder.registerProblem(
            item,
            StarlarkBundle.message("inspection.description.parameters.after.keyword.variadic"),
          )
          continue
        }

        when (item) {
          is StarlarkParameter -> {
            checkDuplicateName(item, seenNames)

            when (item) {
              is StarlarkMandatoryParameter -> {
                if (state == ParameterState.AFTER_OPTIONAL) {
                  holder.registerProblem(
                    item,
                    StarlarkBundle.message("inspection.description.parameters.mandatory.after.optional"),
                  )
                }
              }
              is StarlarkOptionalParameter -> {
                if (state == ParameterState.BEFORE_OPTIONAL) {
                  state = ParameterState.AFTER_OPTIONAL
                }
              }
              is StarlarkVariadicParameter -> {
                if (state == ParameterState.AFTER_VARIADIC) {
                  holder.registerProblem(
                    item,
                    StarlarkBundle.message("inspection.description.parameters.multiple.variadic"),
                  )
                }
                else {
                  state = ParameterState.AFTER_VARIADIC
                }
              }
              is StarlarkKeywordVariadicParameter -> {
                state = ParameterState.AFTER_KEYWORD_VARIADIC
              }
            }
          }

          is StarlarkKeywordOnlyBoundary -> {
            if (boundarySeen || state == ParameterState.AFTER_VARIADIC) {
              holder.registerProblem(
                item,
                StarlarkBundle.message("inspection.description.parameters.multiple.variadic"),
              )
              continue
            }

            boundarySeen = true
            state = ParameterState.AFTER_VARIADIC

            val nextItem = signatureItems.getOrNull(index + 1)
            val isValidFollower = nextItem is StarlarkMandatoryParameter || nextItem is StarlarkOptionalParameter
            if (!isValidFollower) {
              holder.registerProblem(
                item,
                StarlarkBundle.message("inspection.description.parameters.bare.asterisk"),
              )
            }
          }
        }
      }
    }

    private fun checkDuplicateName(parameter: StarlarkParameter, seenNames: MutableSet<String>) {
      val name = parameter.name ?: return
      if (!seenNames.add(name)) {
        holder.registerProblem(
          parameter,
          StarlarkBundle.message("inspection.description.parameters.duplicate.name", name),
        )
      }
    }
  }

  private enum class ParameterState {
    BEFORE_OPTIONAL,
    AFTER_OPTIONAL,
    AFTER_VARIADIC,
    AFTER_KEYWORD_VARIADIC,
  }
}
