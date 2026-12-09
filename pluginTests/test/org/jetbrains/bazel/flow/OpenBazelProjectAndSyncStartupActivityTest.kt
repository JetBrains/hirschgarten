package org.jetbrains.bazel.flow

import com.intellij.ide.impl.OpenProjectTask
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.extensions.ExtensionPointName
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.ex.FileEditorManagerEx
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.project.ex.ProjectManagerEx
import com.intellij.openapi.project.impl.ProjectImpl
import com.intellij.openapi.project.impl.ProjectServiceContainerCustomizer
import com.intellij.openapi.startup.InitProjectActivity
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.toNioPathOrNull
import com.intellij.testFramework.common.timeoutRunBlocking
import com.intellij.testFramework.common.waitUntil
import com.intellij.testFramework.junit5.SystemProperty
import com.intellij.testFramework.junit5.TestApplication
import com.intellij.testFramework.junit5.TestDisposable
import com.intellij.testFramework.junit5.fixture.tempPathFixture
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.jetbrains.bazel.commons.constants.Constants
import org.jetbrains.bazel.config.BazelFeatureFlags
import org.jetbrains.bazel.config.isBazelProject
import org.jetbrains.bazel.startup.setBazelStartupSyncEnabledInTests
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@TestApplication
internal class OpenBazelProjectAndSyncStartupActivityTest {

  private val directoryRoot by tempPathFixture()

  @Test
  @SystemProperty(BazelFeatureFlags.AUTO_OPEN_PROJECT_IF_PRESENT, "true")
  fun `auto links a directory project with dot idea and module bazel when auto open is enabled`(
    @TestDisposable disposable: Disposable,
  ): Unit = timeoutRunBlocking(2.minutes, context = Dispatchers.Default) {
    disableBazelStartupSyncForNewProjects(disposable)

    val projectDir = directoryRoot.toRealPath()
    projectDir.resolve(Project.DIRECTORY_STORE_FOLDER).createDirectories()

    val projectsBefore = ProjectManager.getInstance().openProjects.toSet()
    try {
      // Open without MODULE.bazel first so projectPreInit does not dispose the project during its own open.
      val initialProject = openNormalProject(projectDir)
      initialProject.isBazelProject shouldBe false

      val workspaceFile = projectDir.resolve(Constants.MODULE_BAZEL_FILE_NAME).createFile()
      val projectViewFile = projectDir.resolve(Constants.DEFAULT_PROJECT_VIEW_FILE_NAME).createFile()
      refresh(projectDir)
      refresh(workspaceFile)
      refresh(projectViewFile)

      openBazelProjectPreInitActivity().run(initialProject)

      var reopenedProject: Project? = null
      waitUntil("Project $projectDir was not reopened as a Bazel project", timeout = 30.seconds) {
        reopenedProject = ProjectManager.getInstance().openProjects.firstOrNull {
          it !== initialProject && it !in projectsBefore && it.basePath == projectDir.invariantSeparatorsPathString
        }
        initialProject.isDisposed && reopenedProject != null
      }

      val bazelProject = checkNotNull(reopenedProject)
      bazelProject.isBazelProject shouldBe true
      ProjectImpl.PROJECT_PATH.get(bazelProject) shouldBe workspaceFile
      awaitAndCloseOpenedProjectView(bazelProject, projectViewFile)
    }
    finally {
      closeProjectsOpenedDuringTest(projectsBefore)
    }
  }

  @Test
  @SystemProperty(BazelFeatureFlags.AUTO_OPEN_PROJECT_IF_PRESENT, "false")
  fun `does not auto link a directory project with dot idea when auto open is disabled`(
    @TestDisposable disposable: Disposable,
  ): Unit = timeoutRunBlocking(2.minutes, context = Dispatchers.Default) {
    disableBazelStartupSyncForNewProjects(disposable)

    val projectDir = directoryRoot.toRealPath()
    projectDir.resolve(Project.DIRECTORY_STORE_FOLDER).createDirectories()
    val workspaceFile = projectDir.resolve(Constants.MODULE_BAZEL_FILE_NAME).createFile()
    refresh(projectDir)
    refresh(workspaceFile)

    val projectsBefore = ProjectManager.getInstance().openProjects.toSet()
    try {
      val initialProject = openNormalProject(projectDir)
      initialProject.isBazelProject shouldBe false

      openBazelProjectPreInitActivity().run(initialProject)

      initialProject.isDisposed shouldBe false
      initialProject.isBazelProject shouldBe false
      ProjectManager.getInstance().openProjects.filter { it !in projectsBefore } shouldBe listOf(initialProject)
    }
    finally {
      closeProjectsOpenedDuringTest(projectsBefore)
    }
  }

  private fun disableBazelStartupSyncForNewProjects(disposable: Disposable) {
    ProjectServiceContainerCustomizer.getEp().registerExtension(
      object : ProjectServiceContainerCustomizer {
        override fun serviceRegistered(project: Project) {
          setBazelStartupSyncEnabledInTests(project, false)
        }
      },
      disposable,
    )
  }

  private suspend fun openNormalProject(projectDir: Path): Project =
    checkNotNull(
      ProjectManagerEx.getInstanceEx().openProjectAsync(
        projectDir,
        OpenProjectTask {
          forceOpenInNewFrame = true
          createModule = false
          runConfigurators = false
          runConversionBeforeOpen = false
          showWelcomeScreen = false
        },
      ),
    ) { "Cannot open $projectDir" }

  private fun openBazelProjectPreInitActivity(): InitProjectActivity {
    val activity = ExtensionPointName<InitProjectActivity>("com.intellij.projectPreInit")
      .filterableLazySequence()
      .single { it.implementationClassName == "org.jetbrains.bazel.flow.open.OpenBazelProjectAndSyncStartupActivity" }
      .instance
    return checkNotNull(activity) { "Cannot instantiate OpenBazelProjectAndSyncStartupActivity" }
  }

  private suspend fun awaitAndCloseOpenedProjectView(project: Project, projectViewFile: Path) {
    val fileEditorManager = FileEditorManager.getInstance(project)
    waitUntil("The project view $projectViewFile does not open in an editor", timeout = 1.minutes) {
      fileEditorManager.openFiles.any { it.toNioPathOrNull() == projectViewFile }
    }
    withContext(Dispatchers.EDT) {
      FileEditorManagerEx.getInstanceEx(project).closeAllFiles()
    }
  }

  private suspend fun closeProjectsOpenedDuringTest(projectsBefore: Set<Project>) {
    withContext(NonCancellable) {
      for (project in ProjectManager.getInstance().openProjects) {
        if (project !in projectsBefore && !project.isDisposed) {
          withContext(Dispatchers.EDT) {
            if (!project.isDisposed) {
              (project.serviceIfCreated<FileEditorManager>() as? FileEditorManagerEx)?.closeAllFiles()
            }
          }
          ProjectManagerEx.getInstanceEx().forceCloseProjectAsync(project, save = false)
        }
      }
    }
  }

  private fun refresh(path: Path) {
    VirtualFileManager.getInstance().refreshAndFindFileByNioPath(path) ?: error("Cannot refresh $path")
  }
}
