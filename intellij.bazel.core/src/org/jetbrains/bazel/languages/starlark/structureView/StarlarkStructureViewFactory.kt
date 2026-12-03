package org.jetbrains.bazel.languages.starlark.structureView

import com.intellij.ide.structureView.StructureViewModel
import com.intellij.ide.structureView.StructureViewModelBase
import com.intellij.ide.structureView.StructureViewTreeElement
import com.intellij.ide.structureView.TreeBasedStructureViewBuilder
import com.intellij.ide.structureView.impl.common.PsiTreeElementBase
import com.intellij.ide.util.treeView.smartTree.Sorter
import com.intellij.lang.PsiStructureViewFactory
import com.intellij.openapi.editor.Editor
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import org.jetbrains.bazel.assets.BazelPluginIcons
import org.jetbrains.bazel.languages.starlark.psi.StarlarkAssignmentStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFunctionDeclaration
import org.jetbrains.bazel.languages.starlark.psi.StarlarkNamedElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeAliasStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTypeDeclarationStatement
import org.jetbrains.bazel.languages.starlark.psi.ext.bazel.isBuildFile
import org.jetbrains.bazel.languages.starlark.psi.ext.bazel.isRuleTarget
import org.jetbrains.bazel.languages.starlark.psi.ext.bazel.ruleTargetName
import org.jetbrains.bazel.languages.starlark.psi.ext.bazel.ruleTargets
import org.jetbrains.bazel.languages.starlark.psi.ext.boundNames
import org.jetbrains.bazel.languages.starlark.psi.ext.calledFunctionName
import org.jetbrains.bazel.languages.starlark.psi.ext.isTopLevel
import org.jetbrains.bazel.languages.starlark.repomapping.calculateLabel
import org.jetbrains.bazel.languages.starlark.repomapping.toShortString
import javax.swing.Icon

internal class StarlarkStructureViewFactory : PsiStructureViewFactory {
  override fun getStructureViewBuilder(psiFile: PsiFile): TreeBasedStructureViewBuilder? {
    if (psiFile !is StarlarkFile) return null
    return object : TreeBasedStructureViewBuilder() {
      override fun createStructureViewModel(editor: Editor?): StructureViewModel = StarlarkStructureViewModel(psiFile, editor)
    }
  }
}

private class StarlarkStructureViewModel(file: StarlarkFile, editor: Editor?) :
  StructureViewModelBase(file, editor, StarlarkFileStructureViewElement(file)),
  StructureViewModel.ElementInfoProvider {

  override fun getSorters(): Array<Sorter> = arrayOf(Sorter.ALPHA_SORTER)

  override fun isSuitable(element: PsiElement): Boolean = when (element) {
    is StarlarkFunctionDeclaration, is StarlarkReferenceExpression, is StarlarkTypeAliasStatement -> element.isTopLevel
    is StarlarkCallExpression -> element.isRuleTarget
    else -> false
  }

  override fun isAlwaysShowsPlus(element: StructureViewTreeElement): Boolean = false

  override fun isAlwaysLeaf(element: StructureViewTreeElement): Boolean = element !is StarlarkFileStructureViewElement
}

// presentableText is the Structure item name, locationString is shown gray next to the item name
private class StarlarkFileStructureViewElement(file: StarlarkFile) : PsiTreeElementBase<StarlarkFile>(file) {
  override fun getPresentableText(): String? = element?.name

  override fun getLocationString(): String? {
    val file = element?.takeIf { it.isBuildFile } ?: return null
    val virtualFile = file.virtualFile ?: return null
    return calculateLabel(file.project, virtualFile)?.toShortString(file.project)
  }

  override fun getChildrenBase(): Collection<StructureViewTreeElement> {
    val file = element ?: return emptyList()
    val ruleTargetsByStatement = file.ruleTargets.groupBy { it.parent }
    return buildList {
      for (child in file.children) {
        when (child) {
          is StarlarkFunctionDeclaration, is StarlarkTypeAliasStatement -> add(StarlarkStructureItem(child))
          is StarlarkAssignmentStatement, is StarlarkTypeDeclarationStatement -> child.boundNames.mapTo(this) { StarlarkStructureItem(it) }
        }
        ruleTargetsByStatement[child]?.mapTo(this) { StarlarkRuleStructureItem(it) }
      }
    }
  }
}

private class StarlarkStructureItem(element: StarlarkNamedElement) : PsiTreeElementBase<StarlarkNamedElement>(element) {
  override fun getPresentableText(): String? = element?.name

  override fun getChildrenBase(): Collection<StructureViewTreeElement> = emptyList()
}

private class StarlarkRuleStructureItem(call: StarlarkCallExpression) : PsiTreeElementBase<StarlarkCallExpression>(call) {
  override fun getPresentableText(): String? = element?.ruleTargetName

  override fun getLocationString(): String? = element?.calledFunctionName

  override fun getIcon(open: Boolean): Icon = BazelPluginIcons.bazel

  override fun getChildrenBase(): Collection<StructureViewTreeElement> = emptyList()
}
