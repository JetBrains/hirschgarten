package org.jetbrains.bazel.languages.starlark.psi

import com.intellij.ide.actions.searcheverywhere.PSIPresentationBgRendererWrapper
import com.intellij.ide.vfs.rpcId
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.util.Disposer
import com.intellij.platform.searchEverywhere.SeFilterState
import com.intellij.platform.searchEverywhere.SeItem
import com.intellij.platform.searchEverywhere.SeParams
import com.intellij.psi.PsiElement
import com.intellij.testFramework.common.timeoutRunBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.bazel.languages.starlark.psi.ext.bazel.findRuleTarget
import org.jetbrains.bazel.languages.starlark.psi.ext.bazel.nameArgumentValue
import org.jetbrains.bazel.languages.starlark.psi.ext.bazel.ruleTargets
import org.jetbrains.bazel.searchEverywhere.SeLabelProvider
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.jetbrains.bazel.test.framework.testBazel
import org.jetbrains.bazel.test.framework.testproject.javaLibrary
import org.jetbrains.bazel.test.framework.testproject.sync
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

@BazelTestApplication
internal class StarlarkTargetRuleLookupTest {
  private val myFixture by bazelCodeInsightFixture()
  private val project get() = myFixture.project

  @Test
  fun `lookup keeps the first rule with a duplicate name and misses absent names`(): Unit = timeoutRunBlocking {
    withContext(Dispatchers.EDT) {
      val file = myFixture.addFileToProject(
        "BUILD",
        """
        first_rule(name = "same")
        second_rule(name = "same")
        other_rule(name = "other")
        ignored_rule(name = variable)
        """.trimIndent(),
      ) as StarlarkFile

      assertSame(file.ruleTargets.first(), file.findRuleTarget("same"))
      assertEquals("other", file.findRuleTarget("other")?.nameArgumentValue)
      assertNull(file.findRuleTarget("missing"))
      assertNull(file.findRuleTarget("variable"))
    }
  }

  @Test
  fun `lookup skips a call whose value is assigned`(): Unit = timeoutRunBlocking {
    withContext(Dispatchers.EDT) {
      val file = myFixture.addFileToProject(
        "BUILD",
        """
        metadata = dict(name = "lib")
        filegroup(name = "lib")
        """.trimIndent(),
      ) as StarlarkFile

      assertSame(file.ruleTargets.single(), file.findRuleTarget("lib"))
    }
  }

  @Test
  fun `lookup finds targets in a large build file`(): Unit = timeoutRunBlocking(timeout = 30.seconds) {
    withContext(Dispatchers.EDT) {
      val contents = (0 until 1_500).joinToString("\n") { "rule(name = \"target_$it\")" }
      val file = myFixture.addFileToProject("BUILD", contents) as StarlarkFile

      for (index in 0 until 1_500) {
        assertEquals("target_$index", file.findRuleTarget("target_$index")?.nameArgumentValue)
      }
      assertNull(file.findRuleTarget("target_1500"))
    }
  }

  @Test
  fun `lookup refreshes after a rule name edit`(): Unit = timeoutRunBlocking {
    withContext(Dispatchers.EDT) {
      val file = myFixture.addFileToProject("BUILD", "rule(name = \"old\")") as StarlarkFile
      val rule = requireNotNull(file.findRuleTarget("old"))

      WriteCommandAction.runWriteCommandAction(project) {
        rule.setName("new")
      }

      assertNull(file.findRuleTarget("old"))
      assertEquals("new", file.findRuleTarget("new")?.nameArgumentValue)
    }
  }

  @Test
  fun `search keeps the build file fallback for a macro target`(): Unit = timeoutRunBlocking {
    val file = withContext(Dispatchers.EDT) {
      myFixture.addFileToProject("BUILD", "macro(name = \"other_target\")") as StarlarkFile
    }
    myFixture.testBazel.sync { targets(javaLibrary("//:macro_target")) }

    val found = withLabelProvider { provider ->
      provider.search("macro_target").map { requireNotNull(provider.getPsiElementForItem(it)) }
    }

    assertEquals(1, found.size)
    withContext(Dispatchers.EDT) {
      assertSame(file, found.single())
    }
  }

  @Test
  fun `a label item gives its element to the preview`(): Unit = timeoutRunBlocking {
    val file = withContext(Dispatchers.EDT) {
      myFixture.addFileToProject("BUILD", "java_library(name = \"lib\")") as StarlarkFile
    }
    myFixture.testBazel.sync { targets(javaLibrary("//:lib")) }

    withLabelProvider { provider ->
      val item = provider.search("lib").single()
      val element: PsiElement = requireNotNull(provider.getPsiElementForItem(item))
      withContext(Dispatchers.EDT) {
        assertSame(file, element.containingFile)
      }

      val preview = requireNotNull(provider.getPreviewInfo(item, project)) { "a label item has a preview" }
      assertEquals(file.virtualFile.rpcId(), preview.fileUrl)
    }
  }

  @Test
  fun `two macro targets of one build file are two items`(): Unit = timeoutRunBlocking {
    val file = withContext(Dispatchers.EDT) {
      myFixture.addFileToProject("BUILD", "macro(name = \"other_target\")") as StarlarkFile
    }
    myFixture.testBazel.sync { targets(javaLibrary("//:lib_a"), javaLibrary("//:lib_b")) }

    withLabelProvider { provider ->
      val items = provider.search("lib_")
      assertEquals(2, items.size)
      assertNotEquals(items[0].rawObject, items[1].rawObject)
      readAction {
        for (item in items) {
          assertNull(PSIPresentationBgRendererWrapper.toPsi(item.rawObject), "a raw object is no PSI wrapper")
          assertSame(file, PSIPresentationBgRendererWrapper.toPsi(item.rawObject, project))
        }
      }
    }
  }

  private suspend fun <T> withLabelProvider(block: suspend (SeLabelProvider) -> T): T {
    val provider = SeLabelProvider(project)
    try {
      return block(provider)
    }
    finally {
      Disposer.dispose(provider)
    }
  }

  private suspend fun SeLabelProvider.search(pattern: String): List<SeItem> {
    val found = mutableListOf<SeItem>()
    collectItems(SeParams(pattern, SeFilterState.Empty)) { item ->
      found.add(item)
      true
    }
    return found
  }
}
