package org.jetbrains.bazel.languages.starlark.inspection

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import com.intellij.psi.util.descendants
import com.intellij.psi.util.parents
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.languages.starlark.StarlarkFileType
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallable
import org.jetbrains.bazel.languages.starlark.psi.StarlarkComprehensionExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkDictCompExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElementVisitor
import org.jetbrains.bazel.languages.starlark.psi.StarlarkExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkForStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkListCompExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.forClauses
import org.jetbrains.bazel.languages.starlark.psi.ext.iterable
import org.jetbrains.bazel.languages.starlark.psi.ext.refersToSame
import org.jetbrains.bazel.languages.starlark.psi.ext.simpleName

@ApiStatus.Internal
class StarlarkCollectionMutationDuringIterationInspection : LocalInspectionTool() {
  override fun isAvailableForFile(file: PsiFile): Boolean = file.fileType is StarlarkFileType

  override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor = CollectionMutationVisitor(holder)

  private class CollectionMutationVisitor(private val holder: ProblemsHolder) : StarlarkElementVisitor() {
    override fun visitForStatement(node: StarlarkForStatement) {
      val collection = node.iterable ?: return
      val body = node.statementList ?: return
      reportMutationsOfIteratedCollections(listOf(collection), body)
    }

    override fun visitListCompExpression(node: StarlarkListCompExpression) = checkComprehension(node)

    override fun visitDictCompExpression(node: StarlarkDictCompExpression) = checkComprehension(node)

    private fun checkComprehension(node: StarlarkComprehensionExpression) {
      val collections = node.forClauses.mapNotNull { it.iterable }.toList()
      reportMutationsOfIteratedCollections(collections, node)
    }

    private fun reportMutationsOfIteratedCollections(collectionExpressions: List<StarlarkExpression>, scope: PsiElement) {
      val iteratedCollections = collectionExpressions.filter { it.simpleName != null }
      if (iteratedCollections.isEmpty()) return

      for (element in scope.descendants()) {
        if (element !is StarlarkElement || element.isInsideNestedCallable(scope)) continue
        val mutation = StarlarkMutation.from(element) ?: continue
        if (iteratedCollections.none { mutation.target.refersToSame(it) }) continue
        holder.registerProblem(mutation.problemElement, StarlarkBundle.message("inspection.description.collection.mutation.during.iteration"))
      }
    }

    private fun StarlarkElement.isInsideNestedCallable(scope: PsiElement): Boolean = parents(withSelf = true)
      .takeWhile { it != scope }
      .any { it is StarlarkCallable }
  }
}
