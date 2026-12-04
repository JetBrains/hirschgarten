package org.jetbrains.bazel.clion

import com.intellij.openapi.application.edtWriteAction
import com.intellij.openapi.application.readAction
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent
import com.intellij.openapi.vfs.newvfs.events.VFileDeleteEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.vfs.newvfs.events.VFileMoveEvent
import com.intellij.openapi.vfs.newvfs.events.VFilePropertyChangeEvent
import com.intellij.testFramework.common.timeoutRunBlocking
import com.intellij.testFramework.common.waitUntil
import com.jetbrains.cidr.lang.CLanguageKind
import com.jetbrains.cidr.lang.workspace.OCWorkspace
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.bazel.assertions.assertNotNull
import org.jetbrains.bazel.assertions.assertThat
import org.jetbrains.bazel.assertions.findResolveConfiguration
import org.jetbrains.bazel.assertions.findResolveConfigurations
import org.jetbrains.bazel.config.rootDir
import org.jetbrains.bazel.fixtures.CcTestApplication
import org.jetbrains.bazel.fixtures.clionBazelProjectFixture
import org.jetbrains.bazel.test.framework.BazelVersions
import org.jetbrains.bazel.workspace.fileEvents.BazelFileEventProcessor
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.nio.file.Files

@CcTestApplication
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CcFileEventsTest {

  private val project by clionBazelProjectFixture("clion/file_events", buildProject = true, bazelVersion = BazelVersions.BAZEL_9)

  @Test
  fun testSourceInGlobTakesTheSettingsOfItsTarget(): Unit = timeoutRunBlocking {
    val file = createFile("lib/new.cc")

    val configuration = project.findResolveConfiguration("lib/new.cc")
    assertThat(configuration).isEqualTo(project.findResolveConfiguration("lib/lib.cc"))
    assertThat(configuration.getDeclaredLanguageKind(file)).isEqualTo(CLanguageKind.CPP)

    assertThat(configuration.getCompilerSettings(CLanguageKind.CPP, file))
      .containsSwitches("-DGLOB_COPT")
      .hasDefine("GLOB_DEFINE", "1")
  }

  @Test
  fun testHeaderInGlobTakesTheLanguageOfItsTarget(): Unit = timeoutRunBlocking {
    val file = createFile("lib/new.h")

    val configuration = project.findResolveConfiguration("lib/new.h")
    assertThat(configuration).isEqualTo(project.findResolveConfiguration("lib/lib.cc"))
    assertThat(configuration.getDeclaredLanguageKind(file)).isEqualTo(CLanguageKind.CPP)
  }

  @Test
  fun testSourceOfOtherLanguageInGlobTakesItsLanguage(): Unit = timeoutRunBlocking {
    val file = createFile("lib/new.c")

    val configuration = project.findResolveConfiguration("lib/new.c")
    assertThat(configuration).isEqualTo(project.findResolveConfiguration("lib/lib.cc"))
    assertThat(configuration.getDeclaredLanguageKind(file)).isEqualTo(CLanguageKind.C)
  }

  @Test
  fun testSourceInGlobIsSourceOfTheWorkspaceModule(): Unit = timeoutRunBlocking {
    val file = createFile("lib/other.cc")

    readAction {
      val fileIndex = ProjectFileIndex.getInstance(project)
      assertThat(fileIndex.isInSource(file)).isTrue()
      assertThat(fileIndex.getModuleForFile(file)?.name).isEqualTo(".cc-workspace")

      // the OCWorkspace gives the root, so the file event processing adds no content root
      assertThat(ProjectRootManager.getInstance(project).contentRoots).doesNotContain(file)
    }
  }

  /** A transition builds `//shared` with other copts, so the target has two configurations. */
  @Test
  fun testSourceInTargetOfTwoConfigurationsTakesBoth(): Unit = timeoutRunBlocking {
    val expected = project.findResolveConfigurations("shared/shared.cc")
    assertThat(expected).hasSize(2)

    createFile("shared/new.cc")

    assertThat(project.findResolveConfigurations("shared/new.cc")).containsExactlyInAnyOrderElementsOf(expected)
  }

  /** `common.cc` is in the configurations of both targets, so it does not tell which configuration is of `//pair:first`. */
  @Test
  fun testSourceOfTargetWithSharedSourceTakesTheConfigurationOfItsTarget(): Unit = timeoutRunBlocking {
    assertThat(project.findResolveConfigurations("pair/common.cc")).hasSize(2)

    val file = createFile("pair/first_new.cc")

    val configuration = project.findResolveConfiguration("pair/first_new.cc")
    assertThat(configuration).isEqualTo(project.findResolveConfiguration("pair/first.cc"))
    assertThat(configuration.getCompilerSettings(CLanguageKind.CPP, file))
      .containsSwitches("-DFIRST_COPT")
      .doesNotContainSwitches("-DSECOND_COPT")
  }

  /** The rename takes the file from the glob of `//pair:second` to the glob of `//pair:first`, which share `common.cc`. */
  @Test
  fun testSourceRenamedToTargetWithSharedSourceTakesTheConfigurationOfItsNewTarget(): Unit = timeoutRunBlocking {
    val file = createFile("pair/second_renamed.cc")
    assertThat(project.findResolveConfiguration("pair/second_renamed.cc")).isEqualTo(project.findResolveConfiguration("pair/second.cc"))

    renameFile(file, "first_renamed.cc")

    val configuration = project.findResolveConfiguration("pair/first_renamed.cc")
    assertThat(configuration).isEqualTo(project.findResolveConfiguration("pair/first.cc"))
    assertThat(configuration.getCompilerSettings(CLanguageKind.CPP, file))
      .containsSwitches("-DFIRST_COPT")
      .doesNotContainSwitches("-DSECOND_COPT")
  }

  /** `common.cc` is the only source of both targets, so the files of a target do not give its configuration. */
  @Test
  fun testSourceOfTargetWithOnlySharedSourcesTakesTheConfigurationOfItsTarget(): Unit = timeoutRunBlocking {
    assertThat(project.findResolveConfigurations("alike/common.cc")).hasSize(2)

    val first = createFile("alike/first_new.cc")
    val second = createFile("alike/second_new.cc")

    assertThat(project.findResolveConfiguration("alike/first_new.cc").getCompilerSettings(CLanguageKind.CPP, first))
      .containsSwitches("-DFIRST_COPT")
      .doesNotContainSwitches("-DSECOND_COPT")
    assertThat(project.findResolveConfiguration("alike/second_new.cc").getCompilerSettings(CLanguageKind.CPP, second))
      .containsSwitches("-DSECOND_COPT")
      .doesNotContainSwitches("-DFIRST_COPT")
  }

  /** The sources of the target from the sync have no configuration after the deletion of `solo.cc`. */
  @Test
  fun testSourceOfTargetWithoutItsSyncedSourcesTakesTheConfigurationOfItsTarget(): Unit = timeoutRunBlocking {
    createFile("solo/keep.cc")
    val expected = project.findResolveConfiguration("solo/keep.cc")
    assertThat(expected).isEqualTo(project.findResolveConfiguration("solo/solo.cc"))

    val synced = project.rootDir.findFileByRelativePath("solo/solo.cc").assertNotNull()
    val event = VFileDeleteEvent(this, synced)
    event.path // the path of the event is cached before the file is gone
    edtWriteAction { synced.delete(this) }
    process(event)

    val file = createFile("solo/next.cc")

    val configuration = project.findResolveConfiguration("solo/next.cc")
    assertThat(configuration).isEqualTo(expected)
    assertThat(configuration.getCompilerSettings(CLanguageKind.CPP, file)).containsSwitches("-DSOLO_COPT")
  }

  @Test
  fun testDeletedSourceLeavesItsConfiguration(): Unit = timeoutRunBlocking {
    val file = createFile("lib/deleted.cc")
    val url = file.url
    assertThat(project.findResolveConfigurations("lib/deleted.cc")).isNotEmpty()

    val event = VFileDeleteEvent(this, file)
    event.path // the path of the event is cached before the file is gone
    edtWriteAction { file.delete(this) }
    process(event)

    assertThat(OCWorkspace.getInstance(project).getConfigurationsForFile(url)).isEmpty()
  }

  /** The VFS sends one event for a deleted directory, and the project listener adds one for each file in it. */
  @Test
  fun testSourceOfDeletedDirectoryLeavesItsConfiguration(): Unit = timeoutRunBlocking {
    val file = createFile("nested/deleted/source.cc")
    val url = file.url
    assertThat(project.findResolveConfiguration("nested/deleted/source.cc"))
      .isEqualTo(project.findResolveConfiguration("nested/nested.cc"))

    val directory = file.parent
    edtWriteAction { directory.delete(this) }

    waitUntil("the deleted source leaves its configuration") {
      OCWorkspace.getInstance(project).getConfigurationsForFile(url).isEmpty()
    }
  }

  @Test
  fun testSourceOfMovedDirectoryTakesTheConfigurationOfItsNewTarget(): Unit = timeoutRunBlocking {
    val file = createFile("nested/moved/source.cc")
    val newParent = project.rootDir.findFileByRelativePath("other").assertNotNull()

    edtWriteAction { file.parent.move(this, newParent) }

    val expected = listOf(project.findResolveConfiguration("other/other.cc"))
    waitUntil({ "expected $expected, the moved source has ${project.findResolveConfigurations("other/moved/source.cc")}" }) {
      project.findResolveConfigurations("other/moved/source.cc") == expected
    }
  }

  @Test
  fun testRenamedSourceStaysInItsConfiguration(): Unit = timeoutRunBlocking {
    val file = createFile("lib/before.cc")

    renameFile(file, "after.cc")

    assertThat(project.findResolveConfiguration("lib/after.cc")).isEqualTo(project.findResolveConfiguration("lib/lib.cc"))
  }

  @Test
  fun testSourceRenamedToOtherLanguageTakesItsLanguage(): Unit = timeoutRunBlocking {
    val file = createFile("lib/language.cc")

    renameFile(file, "language.c")

    val configuration = project.findResolveConfiguration("lib/language.c")
    assertThat(configuration).isEqualTo(project.findResolveConfiguration("lib/lib.cc"))
    assertThat(configuration.getDeclaredLanguageKind(file)).isEqualTo(CLanguageKind.C)
  }

  @Test
  fun testSourceRenamedOutOfItsGlobLeavesItsConfiguration(): Unit = timeoutRunBlocking {
    val file = createFile("lib/leaving.cc")
    assertThat(project.findResolveConfigurations("lib/leaving.cc")).isNotEmpty()

    renameFile(file, "leaving.txt")

    assertThat(OCWorkspace.getInstance(project).getConfigurationsForFile(file)).isEmpty()
  }

  @Test
  fun testMovedSourceTakesTheConfigurationOfItsNewTarget(): Unit = timeoutRunBlocking {
    val file = createFile("lib/moved.cc")
    val newParent = project.rootDir.findFileByRelativePath("other").assertNotNull()

    // the event takes the old parent of the file when it is made
    val event = VFileMoveEvent(this, file, newParent)
    edtWriteAction { file.move(this, newParent) }
    process(event)

    // the file has one configuration, so it left the configuration of its old target
    val configuration = project.findResolveConfiguration("other/moved.cc")
    assertThat(configuration).isEqualTo(project.findResolveConfiguration("other/other.cc"))
    assertThat(configuration.getCompilerSettings(CLanguageKind.CPP, file)).containsSwitches("-DOTHER_COPT")
  }

  /** Creates the file and waits for the file event processing of it. */
  private suspend fun createFile(relativePath: String): VirtualFile {
    val path = project.rootDir.toNioPath().resolve(relativePath)
    Files.createDirectories(path.parent)
    Files.writeString(path, "int foo() { return 0; }\n")

    val file = VfsUtil.findFile(path, /* refreshIfNeeded = */ true).assertNotNull()

    // the listener can also process the event of the refresh, a second processing of the file changes nothing
    process(VFileCreateEvent(this, file.parent, file.name, false, null, null, null))

    return file
  }

  /** Renames the file and waits for the file event processing of the rename. */
  private suspend fun renameFile(file: VirtualFile, newName: String) {
    val oldName = file.name
    edtWriteAction { file.rename(this, newName) }
    process(VFilePropertyChangeEvent(this, file, VirtualFile.PROP_NAME, oldName, newName))
  }

  private suspend fun process(event: VFileEvent) {
    BazelFileEventProcessor.getInstance(project).enqueue(listOf(event)).await()
  }
}
