package org.jetbrains.bazel.languages.starlark.formatting

import com.intellij.execution.util.ExecUtil
import com.intellij.formatting.service.FormattingServiceUtil
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.UI
import com.intellij.openapi.application.readAction
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.vfs.refreshAndFindVirtualFile
import com.intellij.psi.PsiManager
import com.intellij.testFramework.common.timeoutRunBlocking
import com.intellij.testFramework.junit5.RegistryKey
import com.intellij.testFramework.junit5.SystemProperty
import com.intellij.testFramework.junit5.SystemPropertyClassLevel
import com.intellij.testFramework.junit5.TestDisposable
import com.intellij.testFramework.junit5.fixture.projectFixture
import com.intellij.testFramework.junit5.fixture.tempPathFixture
import com.intellij.testFramework.replaceService
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.settings.bazel.bazelProjectSettings
import org.jetbrains.bazel.sync.BazelEnvironmentService
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.mock
import org.mockito.Mockito.reset
import org.mockito.Mockito.`when`
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

@BazelTestApplication
@SystemPropertyClassLevel(TrustedProjects.TRUST_HEADLESS_DISABLED_PROPERTY, "false")
internal class StarlarkFormattingServiceTest {
  private val projectDir = tempPathFixture()
  private val project by projectFixture(pathFixture = projectDir, openAfterCreation = true)

  @ParameterizedTest
  @ValueSource(booleans = [true, false])
  fun `buildifier runs only in a trusted project`(trusted: Boolean): Unit = timeoutRunBlocking {
    val root = projectDir.get()
    val marker = root.resolve("buildifier-ran")
    val buildifier = writeExecutableScript(
      posixContent = """
        #!/bin/sh
        touch "$marker"
      """.trimIndent(),
      windowsContent = """
        @echo off
        type nul > "$marker"
      """.trimIndent(),
    )
    project.bazelProjectSettings = project.bazelProjectSettings.withNewBuildifierExecutablePath(buildifier)
    TrustedProjects.setProjectTrusted(project, trusted)

    val buildFile = root.resolve("BUILD")
    buildFile.writeText("x = 1\n")
    val virtualFile = checkNotNull(buildFile.refreshAndFindVirtualFile())
    val psiFile = readAction { PsiManager.getInstance(project).findFile(virtualFile) } as StarlarkFile

    formatBuildFile(psiFile)

    marker.exists() shouldBe trusted
  }

  @ParameterizedTest
  @ValueSource(booleans = [true, false])
  fun `the formatting service handles a Starlark file only in a trusted project`(trusted: Boolean): Unit = timeoutRunBlocking {
    val root = projectDir.get()
    val buildifier = root.resolve("buildifier")
    buildifier.writeText("")
    project.bazelProjectSettings = project.bazelProjectSettings.withNewBuildifierExecutablePath(buildifier)
    TrustedProjects.setProjectTrusted(project, trusted)

    val buildFile = root.resolve("BUILD")
    buildFile.writeText("x = 1\n")
    val virtualFile = checkNotNull(buildFile.refreshAndFindVirtualFile())
    val serviceName = readAction {
      val psiFile = checkNotNull(PsiManager.getInstance(project).findFile(virtualFile))
      FormattingServiceUtil.findService(psiFile, true, true).javaClass.simpleName
    }

    (serviceName == "StarlarkFormattingService") shouldBe trusted
  }

  @ParameterizedTest
  @CsvSource(
    "BUILD, build",
    "BUILD.bazel, build",
    "REPO.bazel, build",
    "VENDOR.bazel, build",
    "MODULE.bazel, module",
    "WORKSPACE, workspace",
    "WORKSPACE.bazel, workspace",
    "defs.bzl, bzl",
  )
  fun `buildifier gets the type of the file`(fileName: String, type: String): Unit = timeoutRunBlocking {
    val root = projectDir.get()
    val arguments = root.resolve("buildifier-arguments")
    val buildifier = writeExecutableScript(
      posixContent = """
        #!/bin/sh
        echo "$@" > "$arguments"
      """.trimIndent(),
      windowsContent = """
        @echo off
        echo %*> "$arguments"
      """.trimIndent(),
    )
    project.bazelProjectSettings = project.bazelProjectSettings.withNewBuildifierExecutablePath(buildifier)
    TrustedProjects.setProjectTrusted(project, true)

    val file = root.resolve(fileName)
    file.writeText("x = 1\n")
    val virtualFile = checkNotNull(file.refreshAndFindVirtualFile())
    val psiFile = readAction { PsiManager.getInstance(project).findFile(virtualFile) } as StarlarkFile

    formatBuildFile(psiFile)

    arguments.readText().trim() shouldBe "--type=$type"
  }

  @Test
  @RegistryKey("ide.run.blocking.cancellable.assert.in.tests", "true")
  @SystemProperty("intellij.progress.task.ignoreHeadless", "true")
  fun `formatting a BUILD file detects buildifier inside a write action`(@TestDisposable disposable: Disposable): Unit =
    timeoutRunBlocking {
      val root = projectDir.get()
      val marker = root.resolve("buildifier-ran")
      val buildifier = writeExecutableScript(
        posixContent = """
          #!/bin/sh
          touch "$marker"
        """.trimIndent(),
        windowsContent = """
          @echo off
          type nul > "$marker"
        """.trimIndent(),
      )
      val environmentService = mock(BazelEnvironmentService::class.java)
      `when`(environmentService.findInPath("buildifier")).thenAnswer { buildifier }
      project.replaceService(BazelEnvironmentService::class.java, environmentService, disposable)
      try {
        project.bazelProjectSettings = project.bazelProjectSettings.withNewBuildifierExecutablePath(null)
        TrustedProjects.setProjectTrusted(project, true)

        val buildFile = root.resolve("BUILD")
        buildFile.writeText("x = 1\n")
        val virtualFile = checkNotNull(buildFile.refreshAndFindVirtualFile())
        val psiFile = readAction { PsiManager.getInstance(project).findFile(virtualFile) } as StarlarkFile

        formatBuildFile(psiFile)

        marker.exists() shouldBe true
      }
      finally {
        withContext(NonCancellable + Dispatchers.UI) {
          reset(environmentService)
        }
        reset(environmentService)
      }
    }

  private fun writeExecutableScript(posixContent: String, windowsContent: String): Path {
    val suffix = if (SystemInfo.isWindows) ".cmd" else ".sh"
    val content = if (SystemInfo.isWindows) windowsContent else posixContent
    return ExecUtil.createTempExecutableScript("buildifier", suffix, content).toPath()
  }
}
