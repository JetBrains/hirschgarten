package org.jetbrains.bazel.ui.status

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.impl.EditorTabColorProvider
import com.intellij.openapi.fileEditor.impl.EditorTabTitleProvider
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.JarFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.vfs.refreshAndFindVirtualFile
import com.intellij.testFramework.ExtensionTestUtil
import com.intellij.testFramework.common.timeoutRunBlocking
import com.intellij.testFramework.replaceService
import com.intellij.ui.EditorNotificationProvider
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldEndWith
import kotlinx.coroutines.CompletableDeferred
import org.jetbrains.bazel.config.BazelPluginBundle
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.testproject.clearSnapshot
import org.jetbrains.bazel.test.framework.testproject.javaLibrary
import org.jetbrains.bazel.test.framework.testproject.sync
import org.jetbrains.bazel.test.framework.testproject.testBazelProjectFixture
import org.jetbrains.bazel.test.framework.testproject.workspaceRoot
import org.jetbrains.bazel.test.framework.testproject.writeFile
import org.jetbrains.bazel.target.targetStorage
import org.jetbrains.bazel.workspace.fileEvents.BazelFileEventProcessor
import org.jetbrains.bazel.workspace.fileEvents.BazelFileEventProcessorResult
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.awt.Color
import java.nio.file.Files
import java.util.function.Function
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.swing.JComponent

@BazelTestApplication
class BazelFileStatusDecoratorTest {
  private val testBazel by testBazelProjectFixture()
  private val project: Project get() = testBazel.project

  private lateinit var synced: VirtualFile
  private lateinit var unsynced: VirtualFile

  @BeforeEach
  fun setUp() {
    // The real processor is busy with the events of the new files, and a busy processor hides every unsynced presentation.
    project.replaceService(BazelFileEventProcessor::class.java, IdleFileEventProcessor, testBazel.disposable)
    val lib = javaLibrary("//lib:lib")
    testBazel.sync {
      targets(lib)
      roots(lib)
    }
    synced = testBazel.writeFile("lib/Synced.java")
    unsynced = testBazel.writeFile("lib/Unsynced.java")
    project.targetStorage.addFileToTargetIdEntry(testBazel.workspaceRoot.resolve("lib/Synced.java"), listOf(lib.key.label))
  }

  @Test
  fun `without an applicable decorator the Bazel presentation shows`() {
    useDecorators(TestDecorator(applicableTo = "Other.java"))

    isUnsynced(synced).shouldBeFalse()
    isUnsynced(unsynced).shouldBeTrue()
    tabColor(unsynced).shouldNotBeNull()
    tabTitle(unsynced).shouldNotBeNull() shouldEndWith BazelPluginBundle.message("sync.status.unsynced.source.file.hint")
    notification(unsynced).shouldNotBeNull()
  }

  @Test
  fun `a null modifier keeps the Bazel presentation`() {
    useDecorators(TestDecorator(applicableTo = unsynced.name))

    tabColor(unsynced).shouldNotBeNull()
    tabTitle(unsynced).shouldNotBeNull()
    notification(unsynced).shouldNotBeNull()
  }

  @Test
  fun `a modifier that returns null hides only its presentation`() {
    useDecorators(
      TestDecorator(
        applicableTo = unsynced.name,
        editorNotification = FileStatusModifier { _, _ -> null },
      ),
    )

    notification(unsynced).shouldBeNull()
    tabColor(unsynced).shouldNotBeNull()
    tabTitle(unsynced).shouldNotBeNull()
  }

  @Test
  fun `a modifier replaces the Bazel presentation`() {
    useDecorators(
      TestDecorator(
        applicableTo = unsynced.name,
        editorTabColor = FileStatusModifier { _, _ -> Color.BLUE },
        editorTabTitle = FileStatusModifier { _, file -> "custom ${file.name}" },
      ),
    )

    tabColor(unsynced) shouldBe Color.BLUE
    tabTitle(unsynced) shouldBe "custom Unsynced.java"
  }

  @Test
  fun `a decorator that reports a file as synced hides all presentations`() {
    useDecorators(
      TestDecorator(
        applicableTo = unsynced.name,
        reportsUnsynced = false,
        editorTabColor = FileStatusModifier { _, _ -> Color.BLUE },
      ),
    )

    isUnsynced(unsynced).shouldBeFalse()
    tabColor(unsynced).shouldBeNull()
    tabTitle(unsynced).shouldBeNull()
    notification(unsynced).shouldBeNull()
  }

  @Test
  fun `the first applicable decorator handles the file`() {
    useDecorators(
      TestDecorator(applicableTo = unsynced.name, editorTabColor = FileStatusModifier { _, _ -> Color.BLUE }),
      TestDecorator(applicableTo = unsynced.name, editorTabColor = FileStatusModifier { _, _ -> Color.RED }),
    )

    tabColor(unsynced) shouldBe Color.BLUE
  }

  @Test
  fun `a refresh of the file status refreshes the presentation of each decorator`() {
    val first = TestDecorator(applicableTo = unsynced.name)
    val second = TestDecorator(applicableTo = "Other.java")
    useDecorators(first, second)

    BazelFileStatusRefresher.getInstance(project).refreshAllFilesPresentation()

    timeoutRunBlocking {
      first.refreshed.await()
      second.refreshed.await()
    }
  }

  @Test
  fun `a sync that imports no targets shows the files as unsynced`() {
    testBazel.sync()

    isUnsynced(unsynced).shouldBeTrue()
  }

  @Test
  fun `before the first sync no file shows as unsynced`() {
    testBazel.clearSnapshot()

    isUnsynced(unsynced).shouldBeFalse()
  }

  @Test
  fun `a source file inside a jar archive is not shown as unsynced`() {
    val jarPath = testBazel.workspaceRoot.resolve("src.jar")
    ZipOutputStream(Files.newOutputStream(jarPath)).use { zip ->
      zip.putNextEntry(ZipEntry("java/util/Random.java"))
      zip.write("package java.util; public class Random {}".toByteArray())
      zip.closeEntry()
    }
    val localJar = checkNotNull(jarPath.refreshAndFindVirtualFile())
    val jarRoot = checkNotNull(JarFileSystem.getInstance().getJarRootForLocalFile(localJar))
    val jarSourceFile = checkNotNull(jarRoot.findFileByRelativePath("java/util/Random.java"))

    isUnsynced(jarSourceFile).shouldBeFalse()
    tabColor(jarSourceFile).shouldBeNull()
    tabTitle(jarSourceFile).shouldBeNull()
    notification(jarSourceFile).shouldBeNull()
  }

  private fun useDecorators(vararg decorators: BazelFileStatusDecorator) {
    ExtensionTestUtil.maskExtensions(BazelFileStatusDecorator.EP_NAME, decorators.toList(), testBazel.disposable)
  }

  private fun isUnsynced(file: VirtualFile): Boolean {
    return runReadAction {
      showAsUnsyncedSourceFile(project, file)
    }
  }

  private fun tabColor(file: VirtualFile): Color? {
    return runReadAction {
      EditorTabColorProvider.EP_NAME.extensionList.bazelProvider().getEditorTabColor(project, file)
    }
  }

  private fun tabTitle(file: VirtualFile): String? = runReadAction {
    EditorTabTitleProvider.EP_NAME.extensionList.bazelProvider().getEditorTabTitle(project, file)
  }

  private fun notification(file: VirtualFile): Function<in FileEditor, out JComponent?>? = runReadAction {
    EditorNotificationProvider.EP_NAME.getExtensions(project).bazelProvider().collectNotificationData(project, file)
  }

  // The providers are internal to the core module, so the test finds them by package.
  private fun <T : Any> Iterable<T>.bazelProvider(): T = single { it.javaClass.packageName == BazelFileStatusDecorator::class.java.packageName }
}

private class TestDecorator(
  private val applicableTo: String,
  private val reportsUnsynced: Boolean = true,
  override val editorTabColor: FileStatusModifier<Color?>? = null,
  override val editorTabTitle: FileStatusModifier<String?>? = null,
  override val editorNotification: FileStatusModifier<Function<in FileEditor, out JComponent?>?>? = null,
) : BazelFileStatusDecorator {
  override fun isApplicable(project: Project, file: VirtualFile): Boolean = file.name == applicableTo

  override fun isUnsynced(project: Project, file: VirtualFile): Boolean = reportsUnsynced

  val refreshed = CompletableDeferred<Unit>()

  override fun refreshPresentation(project: Project) {
    refreshed.complete(Unit)
  }
}

private object IdleFileEventProcessor : BazelFileEventProcessor {
  override suspend fun enqueue(events: List<VFileEvent>) = CompletableDeferred(BazelFileEventProcessorResult.EMPTY)

  override fun isIdle() = true
}
