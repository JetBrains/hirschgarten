package org.jetbrains.bazel.languages.starlark.inspection

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.languages.starlark.StarlarkFileType
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElementVisitor
import org.jetbrains.bazel.languages.starlark.psi.StarlarkLoadStatement
import org.jetbrains.bazel.languages.starlark.psi.ext.loadedFileNameLiteral
import org.jetbrains.bazel.languages.starlark.psi.ext.loadedSymbols
import org.jetbrains.bazel.languages.starlark.psi.ext.localName
import org.jetbrains.bazel.languages.starlark.psi.ext.localNameElement


@ApiStatus.Internal
class StarlarkLoadParametersInspection : LocalInspectionTool() {
  override fun isAvailableForFile(file: PsiFile): Boolean = file.fileType is StarlarkFileType

  override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor = DuplicateLoadSymbolsVisitor(holder)

  private class DuplicateLoadSymbolsVisitor(private val holder: ProblemsHolder) : StarlarkElementVisitor() {
    override fun visitLoadStatement(node: StarlarkLoadStatement) {
      if (node.loadedFileNameLiteral == null) {
        holder.registerProblem(node, StarlarkBundle.message("inspection.description.load.missing.filename"))
        return
      }

      val loadValues = node.loadedSymbols
      if (loadValues.isEmpty()) {
        holder.registerProblem(node, StarlarkBundle.message("inspection.description.load.missing.symbol"))
        return
      }

      val seenLocalNames = mutableSetOf<String>()
      for (value in loadValues) {
        val name = value.localName ?: continue
        val element = value.localNameElement ?: continue
        if (!seenLocalNames.add(name)) {
          holder.registerProblem(element, StarlarkBundle.message("inspection.description.load.name.defined.more.than.once"))
        }
      }
    }
  }
}
