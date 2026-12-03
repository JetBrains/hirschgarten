package org.jetbrains.bazel.languages.starlark.inspection

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.descendantsOfType
import com.intellij.psi.util.isAncestor
import com.intellij.psi.util.parentOfType
import com.intellij.psi.util.parents
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.languages.starlark.StarlarkFileType
import org.jetbrains.bazel.languages.starlark.bazel.BazelGlobalFunctions
import org.jetbrains.bazel.languages.starlark.psi.StarlarkAssignmentStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkBindingSite
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallable
import org.jetbrains.bazel.languages.starlark.psi.StarlarkComprehensionExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElementVisitor
import org.jetbrains.bazel.languages.starlark.psi.StarlarkExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.StarlarkForStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFunctionDeclaration
import org.jetbrains.bazel.languages.starlark.psi.StarlarkLambdaExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkLoadStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeDeclarationStatement
import org.jetbrains.bazel.languages.starlark.psi.ext.boundNames
import org.jetbrains.bazel.languages.starlark.psi.ext.calledFunctionName
import org.jetbrains.bazel.languages.starlark.psi.ext.forClauses
import org.jetbrains.bazel.languages.starlark.psi.ext.isBinding
import org.jetbrains.bazel.languages.starlark.psi.ext.isQualified
import org.jetbrains.bazel.languages.starlark.psi.ext.loadedSymbols
import org.jetbrains.bazel.languages.starlark.psi.ext.localName
import org.jetbrains.bazel.languages.starlark.psi.ext.parameters
import org.jetbrains.bazel.languages.starlark.psi.ext.referenceByQualifier
import org.jetbrains.bazel.languages.starlark.psi.ext.stringLiteralExpression
import org.jetbrains.bazel.languages.starlark.utils.isInTypeExpression

@ApiStatus.Internal
class StarlarkVariableUsageInspection : LocalInspectionTool() {
  override fun isAvailableForFile(file: PsiFile): Boolean = file.fileType is StarlarkFileType

  override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor = VariableUsagesVisitor(holder)

  private class VariableUsagesVisitor(private val holder: ProblemsHolder) : StarlarkElementVisitor() {
    private var scopeIndex: StarlarkScopeIndex? = null
    private var knownGlobalNames: Set<String> = emptySet()

    override fun visitFile(psiFile: PsiFile) {
      val file = psiFile as? StarlarkFile ?: return
      scopeIndex = StarlarkScopeIndex.getOrBuild(file)
      knownGlobalNames = BazelGlobalFunctions.all(at = psiFile).keys
      file.descendantsOfType<StarlarkReferenceExpression>().forEach(::checkReference)
    }

    private fun checkReference(ref: StarlarkReferenceExpression) {
      val index = scopeIndex ?: return
      val name = ref.name ?: return
      if (!shouldAnalyzeReference(ref, name)) return

      when (val usage = index.analyzeReferenceUsage(ref)) {
        is StarlarkScopeIndex.RefUsage.BeforeAssignment -> {
          holder.registerProblem(
            ref,
            StarlarkBundle.message("inspection.description.variable.referenced.before.assignment", usage.kind, name),
          )
        }

        StarlarkScopeIndex.RefUsage.Bound -> return
        StarlarkScopeIndex.RefUsage.Unbound -> {
          if (ref.parentOfType<StarlarkComprehensionExpression>() == null && ref.reference?.resolve() != null) return
          holder.registerProblem(ref, StarlarkBundle.message("inspection.description.variable.undefined", name))
        }
      }
    }

    private fun shouldAnalyzeReference(ref: StarlarkReferenceExpression, name: String): Boolean {
      if (name == "_") return false
      if (ref.isBinding) return false
      if (ref.isQualified || ref.referenceByQualifier != null) return false
      if (ref.isInTypeExpression()) return false
      if (name in knownGlobalNames) return false
      return true
    }

  }


  private class StarlarkScopeIndex private constructor(private val scopeDataByScope: Map<PsiElement, ScopeData>) {
    enum class ScopeKind { FILE, FUNCTION }

    data class ScopeData(
      val firstAssignmentByName: Map<String, Int>,
      val callOffsetsByFunctionName: Map<String, List<Int>>,
      val parentScope: PsiElement?,
      val kind: ScopeKind,
    ) {
      val isFunctionScope: Boolean get() = kind == ScopeKind.FUNCTION
      val label: String
        get() = when (kind) {
          ScopeKind.FILE -> GLOBAL
          ScopeKind.FUNCTION -> LOCAL
        }
    }

    sealed interface RefUsage {
      data class BeforeAssignment(val kind: String) : RefUsage
      data object Bound : RefUsage
      data object Unbound : RefUsage
    }

    fun analyzeReferenceUsage(ref: StarlarkReferenceExpression): RefUsage {
      val name = ref.name ?: return RefUsage.Unbound
      val currentScope = nearestScopeOwner(ref) ?: return RefUsage.Unbound
      val currentScopeData = scopeDataByScope[currentScope] ?: return RefUsage.Unbound

      if (isBoundByEnclosingComprehension(ref, name)) return RefUsage.Bound

      currentScopeData.firstAssignmentByName[name]?.let { offset ->
        return if (ref.textOffset < offset) RefUsage.BeforeAssignment(currentScopeData.label) else RefUsage.Bound
      }

      var outer = currentScopeData.parentScope
      while (outer != null) {
        val outerData = scopeDataByScope[outer] ?: break
        val outerFirstOffset = outerData.firstAssignmentByName[name]
        if (outerFirstOffset != null) {
          if (outerData.isFunctionScope && isFreeRefBeforeOuterAssignment(currentScope, outerData, outerFirstOffset)) {
            return RefUsage.BeforeAssignment(FREE)
          }
          return RefUsage.Bound
        }
        outer = outerData.parentScope
      }

      return RefUsage.Unbound
    }

    private fun isBoundByEnclosingComprehension(ref: StarlarkReferenceExpression, name: String): Boolean = ref
      .parents(withSelf = false)
      .filterIsInstance<StarlarkComprehensionExpression>()
      .any { comp ->
        val targets = comp.boundNames
        val firstTarget = targets.minByOrNull { it.textOffset } ?: return@any false
        if (comp.iterableForTarget(firstTarget).isAncestor(ref)) return@any false
        val isBodyExpression = ref.textOffset < firstTarget.textOffset
        targets.any { it.name == name && (isBodyExpression || it.textOffset < ref.textOffset) }
      }

    private fun StarlarkComprehensionExpression.iterableForTarget(target: StarlarkReferenceExpression): StarlarkExpression? =
      forClauses.firstOrNull { it.target.isAncestor(target) }?.iterable

    // Handles simple outer->inner calls only. Does not cover deep call chains or indirect calls (e.g., via aliases or containers).
    private fun isFreeRefBeforeOuterAssignment(currentScope: PsiElement, outerData: ScopeData, outerFirstOffset: Int): Boolean {
      val innerFunction = currentScope as? StarlarkFunctionDeclaration ?: return false
      val innerFunctionName = innerFunction.name ?: return false
      val callOffsets = outerData.callOffsetsByFunctionName[innerFunctionName] ?: return false
      return callOffsets.any { it < outerFirstOffset }
    }

    private fun nearestScopeOwner(element: PsiElement): PsiElement? = element
      .parents(withSelf = true)
      .firstOrNull { isScopeOwner(it) && !(it as? StarlarkCallable)?.parameterList.isAncestor(element) }

    companion object {
      private const val GLOBAL = "Global"
      private const val LOCAL = "Local"
      private const val FREE = "Free"

      fun getOrBuild(file: StarlarkFile): StarlarkScopeIndex =
        CachedValuesManager.getCachedValue(file) {
          CachedValueProvider.Result.create(build(file), PsiModificationTracker.MODIFICATION_COUNT, file)
        }

      private fun build(file: StarlarkFile): StarlarkScopeIndex {
        data class MutableScopeData(
          val firstAssignmentByName: LinkedHashMap<String, Int>,
          val callOffsetsByFunctionName: LinkedHashMap<String, MutableList<Int>>,
          val parentScope: PsiElement?,
          val kind: ScopeKind,
        )

        val mutable = linkedMapOf<PsiElement, MutableScopeData>()

        fun ensureScope(scope: PsiElement, parentScope: PsiElement?) {
          if (scope !in mutable) {
            mutable[scope] = MutableScopeData(
              firstAssignmentByName = linkedMapOf(),
              callOffsetsByFunctionName = linkedMapOf(),
              parentScope = parentScope,
              kind = when (scope) {
                is StarlarkFile -> ScopeKind.FILE
                is StarlarkCallable -> ScopeKind.FUNCTION
                else -> error("Unexpected scope type: ${scope::class.java.name}")
              },
            )
          }
        }

        fun putFirstBinding(scope: PsiElement?, name: String?, offset: Int) {
          if (name == null) return
          val data = scope?.let(mutable::get) ?: return
          if (name !in data.firstAssignmentByName) data.firstAssignmentByName[name] = offset
        }

        fun putCallableParameters(scope: PsiElement, callable: StarlarkCallable) =
          callable.parameters.forEach { putFirstBinding(scope, it.name, it.textOffset) }

        fun putTargetBindings(scope: PsiElement?, site: StarlarkBindingSite) =
          site.boundNames.forEach { putFirstBinding(scope, it.name, it.textOffset) }

        fun walk(node: PsiElement, currentScope: PsiElement?) {
          val scopeForNode = if (isScopeOwner(node)) node else currentScope
          if (scopeForNode === node) ensureScope(scopeForNode, currentScope)

          when (node) {
            is StarlarkAssignmentStatement,
            is StarlarkTypeDeclarationStatement,
            is StarlarkForStatement -> putTargetBindings(currentScope, node)
            is StarlarkFunctionDeclaration -> {
              putFirstBinding(currentScope, node.name, node.textOffset)
              putCallableParameters(node, node)
            }
            is StarlarkLambdaExpression -> putCallableParameters(node, node)
            is StarlarkLoadStatement -> {
              for (value in node.loadedSymbols) {
                putFirstBinding(
                  scopeForNode,
                  value.localName,
                  value.stringLiteralExpression?.textOffset ?: value.textOffset,
                )
              }
            }
            is StarlarkCallExpression -> {
              val calledName = node.calledFunctionName
              val data = scopeForNode?.let(mutable::get)
              if (calledName != null && data != null) {
                data.callOffsetsByFunctionName.getOrPut(calledName) { mutableListOf() } += node.textOffset
              }
            }
          }

          var child = node.firstChild
          while (child != null) {
            walk(child, scopeForNode)
            child = child.nextSibling
          }
        }

        walk(file, null)

        val immutable = mutable.mapValues { (_, data) ->
          ScopeData(
            firstAssignmentByName = data.firstAssignmentByName.toMap(),
            callOffsetsByFunctionName = data.callOffsetsByFunctionName.mapValues { it.value.toList() },
            parentScope = data.parentScope,
            kind = data.kind,
          )
        }

        return StarlarkScopeIndex(immutable)
      }

      private fun isScopeOwner(element: PsiElement): Boolean =
        element is StarlarkFile || element is StarlarkCallable
    }
  }
}
