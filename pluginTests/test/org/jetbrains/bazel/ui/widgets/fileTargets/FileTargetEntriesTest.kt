package org.jetbrains.bazel.ui.widgets.fileTargets

import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceConfiguration
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceConfigurationId
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceConfigurationSummary
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import org.junit.jupiter.api.Test

class FileTargetEntriesTest {
  private val lib = Label.parse("//lib:lib")
  private val app = Label.parse("//app:app")
  private val target = WorkspaceConfigurationId.of("abcdef1")
  private val exec = WorkspaceConfigurationId.of("abcdef2")
  private val transition = WorkspaceConfigurationId.of("abcdef3")
  private val unknown = WorkspaceConfigurationId.of("abcdef4")

  private val configurations = mapOf(
    target to configuration(target, "darwin_arm64-fastbuild"),
    exec to configuration(exec, "darwin_arm64-opt-exec"),
    transition to configuration(transition, "darwin_arm64-fastbuild"),
  )

  @Test
  fun `labels without a conflict have no configuration name`() {
    val entries = fileTargetEntries(listOf(WorkspaceTargetKey(lib, target), WorkspaceTargetKey(app, exec)), configurations::get)

    entries shouldBe listOf(FileTargetEntry(lib, null), FileTargetEntry(app, null))
  }

  @Test
  fun `a label without a conflict has no configuration name next to a label with a conflict`() {
    val entries = fileTargetEntries(
      listOf(WorkspaceTargetKey(lib, target), WorkspaceTargetKey(app, target), WorkspaceTargetKey(lib, exec)),
      configurations::get,
    )

    entries shouldBe listOf(
      FileTargetEntry(lib, "darwin_arm64-fastbuild"),
      FileTargetEntry(lib, "darwin_arm64-opt-exec"),
      FileTargetEntry(app, null),
    )
  }

  @Test
  fun `the same key twice is no conflict`() {
    val entries = fileTargetEntries(listOf(WorkspaceTargetKey(lib, target), WorkspaceTargetKey(lib, target)), configurations::get)

    entries shouldBe listOf(FileTargetEntry(lib, null))
  }

  @Test
  fun `equal mnemonics get the configuration id`() {
    val entries = fileTargetEntries(listOf(WorkspaceTargetKey(lib, target), WorkspaceTargetKey(lib, transition)), configurations::get)

    entries shouldBe listOf(
      FileTargetEntry(lib, "darwin_arm64-fastbuild abcdef1"),
      FileTargetEntry(lib, "darwin_arm64-fastbuild abcdef3"),
    )
  }

  @Test
  fun `a configuration without a summary gets its id`() {
    val entries = fileTargetEntries(listOf(WorkspaceTargetKey(lib, target), WorkspaceTargetKey(lib, unknown)), configurations::get)

    entries shouldBe listOf(FileTargetEntry(lib, "darwin_arm64-fastbuild"), FileTargetEntry(lib, "abcdef4"))
  }

  private fun configuration(id: WorkspaceConfigurationId, mnemonic: String): WorkspaceConfiguration =
    WorkspaceConfiguration(
      id = id,
      summary = WorkspaceConfigurationSummary(
        hash = id.shortChecksum!!,
        mnemonic = mnemonic,
        platformName = "darwin_arm64",
        cpu = "darwin_arm64",
        isTool = mnemonic.endsWith("-exec"),
      ),
      fragments = emptyList(),
    )
}
