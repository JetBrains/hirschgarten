package org.jetbrains.bazel.ui.projectTree

import com.intellij.ide.projectView.ProjectViewSettings
import com.intellij.ide.projectView.ViewSettings
import com.intellij.ide.projectView.impl.nodes.PsiDirectoryNode
import com.intellij.ide.projectView.impl.nodes.PsiFileNode
import com.intellij.openapi.application.readAction
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.refreshAndFindVirtualDirectory
import com.intellij.platform.workspace.jps.entities.ContentRootEntity
import com.intellij.platform.workspace.jps.entities.ModuleId
import com.intellij.platform.workspace.storage.entities
import com.intellij.psi.PsiManager
import com.intellij.testFramework.common.timeoutRunBlocking
import com.intellij.testFramework.junit5.SystemPropertyClassLevel
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.testproject.addJavaModule
import org.jetbrains.bazel.test.framework.testproject.projectDirectories
import org.jetbrains.bazel.test.framework.testproject.testBazelProjectFixture
import org.jetbrains.bazel.test.framework.testproject.updateWorkspaceModel
import org.jetbrains.bazel.test.framework.testproject.virtualFileUrlManager
import org.jetbrains.bazel.test.framework.testproject.workspaceRoot
import org.jetbrains.bazel.workspace.importer.JAVA_SOURCE_ROOT_TYPE
import org.jetbrains.bazel.workspace.importer.SourceRootBuilder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

@BazelTestApplication
@SystemPropertyClassLevel(propertyKey = "intellij.testFramework.rethrow.logged.errors", propertyValue = "true")
internal class BazelProjectTreeRootsUpdateTest {
  private val testBazel by testBazelProjectFixture()

  private val project get() = testBazel.project

  @Test
  fun `project tree reflects updated source roots in the same project`(): Unit = timeoutRunBlocking {
    val packageRoot = testBazel.workspaceRoot.resolve("common").createDirectories()
    packageRoot.resolve("BUILD.bazel").writeText("")
    val mergedSourceRoot = packageRoot.resolve("src/main/java")
    val deepSourceRoot = mergedSourceRoot.resolve("com/example/common").createDirectories()
    deepSourceRoot.resolve("Common.java").writeText("package com.example.common; class Common {}")
    VfsUtil.markDirtyAndRefresh(false, true, true, testBazel.workspaceRoot.refreshAndFindVirtualDirectory()!!)

    setSourceRoots(deepSourceRoot)
    testBazel.projectDirectories {
      include(".")
    }

    val compactSettings = compactMiddlePackagesSettings()
    readAction {
      val packageNode = directoryNode("common", compactSettings)
      val children = packageNode.children
      val collapsedNode = children.filterIsInstance<PsiDirectoryNode>().single()
      assertEquals(deepSourceRoot, collapsedNode.value.virtualFile.toNioPath())
      collapsedNode.parent = packageNode
      assertNodeName("src/main/java/com/example/common", collapsedNode)
      assertEquals(listOf("BUILD.bazel"), children.filterIsInstance<PsiFileNode>().map { it.value.name })
      assertEquals(listOf("Common.java"), collapsedNode.children.filterIsInstance<PsiFileNode>().map { it.value.name })
    }

    setSourceRoots(mergedSourceRoot)

    readAction {
      val packageNode = directoryNode("common", compactSettings)
      val children = packageNode.children
      val collapsedNode = children.filterIsInstance<PsiDirectoryNode>().single()
      assertEquals(mergedSourceRoot, collapsedNode.value.virtualFile.toNioPath())
      collapsedNode.parent = packageNode
      assertNodeName("src/main/java", collapsedNode)
      assertEquals(listOf("BUILD.bazel"), children.filterIsInstance<PsiFileNode>().map { it.value.name })

      val packageChild = collapsedNode.children.filterIsInstance<PsiDirectoryNode>().single()
      assertEquals(deepSourceRoot, packageChild.value.virtualFile.toNioPath())
      packageChild.parent = collapsedNode
      assertNodeName("com/example/common", packageChild)
      assertEquals(listOf("Common.java"), packageChild.children.filterIsInstance<PsiFileNode>().map { it.value.name })
    }
  }

  private fun setSourceRoots(vararg sourceRoots: Path) {
    testBazel.updateWorkspaceModel { storage ->
      storage.entities<ContentRootEntity>().toList().forEach(storage::removeEntity)
      val module = storage.resolve(ModuleId("target")) ?: storage.addJavaModule("target")
      val roots = sourceRoots.map {
        SourceRootBuilder.ResolvedSourceRoot(it, generated = false, rootType = JAVA_SOURCE_ROOT_TYPE)
      }
      SourceRootBuilder.write(roots, module, testBazel.workspaceRoot, testBazel.virtualFileUrlManager, storage)
    }
  }

  private fun assertNodeName(expected: String, node: PsiDirectoryNode) {
    node.update()
    val presentation = node.presentation
    assertEquals(expected, presentation.presentableText)
    val displayedName = if (presentation.coloredText.isEmpty()) {
      presentation.presentableText
    }
    else {
      presentation.coloredText.joinToString("") { it.text }.trimEnd()
    }
    assertEquals(expected, displayedName)
  }

  private fun directoryNode(relativePath: String, settings: ViewSettings): PsiDirectoryNode {
    val directory = PsiManager.getInstance(project).findDirectory(
      testBazel.workspaceRoot.resolve(relativePath).refreshAndFindVirtualDirectory()!!,
    )!!
    val node = PsiDirectoryNode(project, directory, settings)
    return BazelTreeStructureProvider().modify(node, listOf(node), settings).single() as PsiDirectoryNode
  }

  private fun compactMiddlePackagesSettings(): ViewSettings =
    object : ProjectViewSettings {
      override fun isFlattenPackages(): Boolean = false

      override fun isFlattenModules(): Boolean = false

      override fun isHideEmptyMiddlePackages(): Boolean = true

      override fun isAbbreviatePackageNames(): Boolean = false

      override fun isShowExcludedFiles(): Boolean = true
    }
}
