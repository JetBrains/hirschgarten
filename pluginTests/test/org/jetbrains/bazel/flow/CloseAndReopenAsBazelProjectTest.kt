package org.jetbrains.bazel.flow

import com.intellij.ide.GeneralSettings
import com.intellij.ide.impl.OpenProjectTask
import com.intellij.ide.impl.ProjectUtil
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.ex.FileEditorManagerEx
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.project.ex.ProjectManagerEx
import com.intellij.openapi.project.impl.ProjectImpl
import com.intellij.openapi.project.impl.ProjectServiceContainerCustomizer
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.toNioPathOrNull
import com.intellij.project.stateStore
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
import org.jetbrains.bazel.flow.open.BazelProjectStoreDescriptor
import org.jetbrains.bazel.flow.open.closeAndReopenAsBazelProject
import org.jetbrains.bazel.startup.setBazelStartupSyncEnabledInTests
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.time.Duration.Companion.minutes

@TestApplication
internal class CloseAndReopenAsBazelProjectTest {

  private val directoryRoot by tempPathFixture()

  @Test
  @SystemProperty(BazelFeatureFlags.AUTO_OPEN_PROJECT_IF_PRESENT, "false")
  fun `reopening a directory project as a Bazel project closes the old project`(
    @TestDisposable disposable: Disposable,
  ): Unit = timeoutRunBlocking(2.minutes, context = Dispatchers.Default) {
    disableBazelStartupSyncForNewProjects(disposable)

    val projectDir = directoryRoot.toRealPath()
    projectDir.resolve(Project.DIRECTORY_STORE_FOLDER).createDirectories()
    val workspaceFile = projectDir.resolve(Constants.MODULE_BAZEL_FILE_NAME).createFile()
    val projectViewFile = projectDir.resolve(Constants.DEFAULT_PROJECT_VIEW_FILE_NAME).createFile()
    refresh(projectDir)
    refresh(workspaceFile)
    refresh(projectViewFile)

    withConfirmOpenNewProjectAsk {
      val projectsBefore = ProjectManager.getInstance().openProjects.toSet()
      try {
        val initialProject = checkNotNull(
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
        initialProject.isBazelProject shouldBe false

        closeAndReopenAsBazelProject(initialProject, workspaceFile)

        initialProject.isDisposed shouldBe true
        val reopenedProject = ProjectManager.getInstance().openProjects.filter { it !in projectsBefore }.single()
        reopenedProject.isBazelProject shouldBe true
        ProjectImpl.PROJECT_PATH.get(reopenedProject) shouldBe workspaceFile
        reopenedProject.basePath shouldBe projectDir.invariantSeparatorsPathString
        val descriptor = reopenedProject.stateStore.storeDescriptor as BazelProjectStoreDescriptor
        descriptor.projectViewFile shouldBe projectViewFile
        awaitAndCloseOpenedProjectView(reopenedProject, projectViewFile)
      }
      finally {
        closeProjectsOpenedDuringTest(projectsBefore)
      }
    }
  }

  @Test
  @SystemProperty(BazelFeatureFlags.AUTO_OPEN_PROJECT_IF_PRESENT, "false")
  fun `reopening a Bazel project with another project view closes the old project`(
    @TestDisposable disposable: Disposable,
  ): Unit = timeoutRunBlocking(2.minutes, context = Dispatchers.Default) {
    disableBazelStartupSyncForNewProjects(disposable)

    val projectDir = directoryRoot.toRealPath()
    val workspaceFile = projectDir.resolve(Constants.MODULE_BAZEL_FILE_NAME).createFile()
    val defaultProjectViewFile = projectDir.resolve(Constants.DEFAULT_PROJECT_VIEW_FILE_NAME).createFile()
    val customProjectViewFile = projectDir.resolve("custom.bazelproject").createFile()
    refresh(projectDir)
    refresh(workspaceFile)
    refresh(defaultProjectViewFile)
    refresh(customProjectViewFile)

    withConfirmOpenNewProjectAsk {
      val projectsBefore = ProjectManager.getInstance().openProjects.toSet()
      try {
        val initialProject = checkNotNull(
          ProjectUtil.openOrImportAsync(
            workspaceFile,
            OpenProjectTask { forceOpenInNewFrame = true },
          ),
        ) { "Cannot open $workspaceFile" }
        initialProject.isBazelProject shouldBe true
        awaitAndCloseOpenedProjectView(initialProject, defaultProjectViewFile)

        closeAndReopenAsBazelProject(initialProject, customProjectViewFile)

        initialProject.isDisposed shouldBe true
        val reopenedProject = ProjectManager.getInstance().openProjects.filter { it !in projectsBefore }.single()
        reopenedProject.isBazelProject shouldBe true
        ProjectImpl.PROJECT_PATH.get(reopenedProject) shouldBe customProjectViewFile
        reopenedProject.basePath shouldBe projectDir.invariantSeparatorsPathString
        val descriptor = reopenedProject.stateStore.storeDescriptor as BazelProjectStoreDescriptor
        descriptor.projectViewFile shouldBe customProjectViewFile
        awaitAndCloseOpenedProjectView(reopenedProject, customProjectViewFile)
      }
      finally {
        closeProjectsOpenedDuringTest(projectsBefore)
      }
    }
  }

  private suspend fun withConfirmOpenNewProjectAsk(action: suspend () -> Unit) {
    val generalSettings = GeneralSettings.getInstance()
    val previousConfirmMode = generalSettings.confirmOpenNewProject
    generalSettings.confirmOpenNewProject = GeneralSettings.OPEN_PROJECT_ASK
    try {
      action()
    }
    finally {
      generalSettings.confirmOpenNewProject = previousConfirmMode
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
