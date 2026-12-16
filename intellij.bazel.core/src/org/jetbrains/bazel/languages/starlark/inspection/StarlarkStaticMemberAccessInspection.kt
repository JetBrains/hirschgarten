package org.jetbrains.bazel.languages.starlark.inspection

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.parentOfType
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.languages.starlark.StarlarkFileType
import org.jetbrains.bazel.languages.starlark.psi.StarlarkAssignmentStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkAugAssignmentStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElementVisitor
import org.jetbrains.bazel.languages.starlark.psi.StarlarkExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.StarlarkForStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFunctionDeclaration
import org.jetbrains.bazel.languages.starlark.psi.StarlarkIfStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStatement
import org.jetbrains.bazel.languages.starlark.psi.ext.assignedValue
import org.jetbrains.bazel.languages.starlark.psi.ext.bindingSite
import org.jetbrains.bazel.languages.starlark.psi.ext.boundNames
import org.jetbrains.bazel.languages.starlark.psi.ext.qualifier
import org.jetbrains.bazel.languages.starlark.psi.ext.simpleName

@ApiStatus.Internal
class StarlarkStaticMemberAccessInspection : LocalInspectionTool() {
  override fun isAvailableForFile(file: PsiFile): Boolean = file.fileType is StarlarkFileType

  override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
    val file = holder.file as? StarlarkFile ?: return PsiElementVisitor.EMPTY_VISITOR
    val loadedSymbols = StarlarkFileLoadedSymbols.create(file)
    return StaticMemberAccessVisitor(holder, loadedSymbols)
  }

  private class StaticMemberAccessVisitor(
    private val holder: ProblemsHolder,
    private val loadedSymbols: StarlarkFileLoadedSymbols,
  ) : StarlarkElementVisitor() {
    override fun visitReferenceExpression(node: StarlarkReferenceExpression) {
      val receiver = node.qualifier ?: return
      val memberName = node.name ?: return
      val valueKind = staticValueKind(receiver) ?: return
      if (valueKind.hasMethod(memberName)) return

      holder.registerProblem(
        node,
        StarlarkBundle.message(
          "inspection.description.value.no.field.or.method",
          receiver.text, valueKind.typeName, memberName,
        ),
      )
    }

    private fun staticValueKind(receiver: StarlarkExpression): StarlarkLiteralValueKind? {
      receiver.literalValueKind?.let { return it }
      val name = receiver.simpleName ?: return null
      if (!loadedSymbols.isEmpty) loadedSymbols.findByReference(receiver)?.staticValueKind?.let { return it }
      val binding = receiver.reference?.resolve() as? StarlarkReferenceExpression ?: return null
      if (binding.bindingSite !is StarlarkAssignmentStatement) return null

      val scope = binding.parentOfType<StarlarkFunctionDeclaration>() ?: binding.containingFile
      val valueKinds = CachedValuesManager.getCachedValue(scope) {
        val statements = when (scope) {
          is StarlarkFunctionDeclaration -> scope.statementList?.statements.orEmpty()
          else -> scope.children.filterIsInstance<StarlarkStatement>()
        }
        CachedValueProvider.Result.create(knownValueKinds(statements), scope)
      }
      return valueKinds[name]
    }
  }

  private companion object {
    fun knownValueKinds(statements: List<StarlarkStatement>): Map<String, StarlarkLiteralValueKind?> {
      val kinds = mutableMapOf<String, StarlarkLiteralValueKind?>()

      fun recordWrite(name: String?, kind: StarlarkLiteralValueKind?) {
        if (name == null) return
        if (name !in kinds) {
          kinds[name] = kind
        } else if (kinds[name] != kind) {
          kinds[name] = null
        }
      }

      fun visit(statement: StarlarkStatement) {
        ProgressManager.checkCanceled()
        when (statement) {
          is StarlarkAssignmentStatement -> statement.boundNames.forEach { recordWrite(it.name, it.assignedValue?.literalValueKind) }
          is StarlarkAugAssignmentStatement -> recordWrite(statement.leftHandSide.simpleName, null)
          is StarlarkFunctionDeclaration -> recordWrite(statement.name, null)
          is StarlarkIfStatement -> statement.statementListList.forEach { block -> block.statements.forEach { visit(it) } }
          is StarlarkForStatement -> {
            statement.boundNames.forEach { recordWrite(it.name, null) }
            statement.statementList?.statements?.forEach { visit(it) }
          }
        }
      }

      statements.forEach { visit(it) }
      return kinds
    }
  }
}
