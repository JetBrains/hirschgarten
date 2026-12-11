package org.jetbrains.bazel.ui.widgets.fileTargets

import com.intellij.openapi.vfs.newvfs.events.ChildInfo
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent
import com.intellij.testFramework.common.timeoutRunBlocking
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceConfigurationId
import org.jetbrains.bazel.target.targetStorage
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.testproject.buildServer
import org.jetbrains.bazel.test.framework.testproject.javaLibrary
import org.jetbrains.bazel.test.framework.testproject.projectDirectories
import org.jetbrains.bazel.test.framework.testproject.sync
import org.jetbrains.bazel.test.framework.testproject.testBazelProjectFixture
import org.jetbrains.bazel.test.framework.testproject.writeFile
import org.jetbrains.bazel.workspace.fileEvents.DefaultBazelFileEventProcessor
import org.junit.jupiter.api.Test

@BazelTestApplication
class FileTargetEntriesAfterCreateTest {
  private val testBazel by testBazelProjectFixture()

  @Test
  fun `a new source in an unconditional glob has the same configuration rows as its sibling`() {
    testBazel.buildServer()
    testBazel.projectDirectories { include(".") }
    testBazel.writeFile("MODULE.bazel")
    testBazel.writeFile("pkg/BUILD.bazel", """java_library(name = "lib", srcs = glob(["*.java"]))""")
    val existing = testBazel.writeFile("pkg/Existing.java")
    val first = javaLibrary("//pkg:lib") {
      configuration(WorkspaceConfigurationId.of("abcdef1"))
      srcs("pkg/Existing.java")
    }
    val second = javaLibrary("//pkg:lib") {
      configuration(WorkspaceConfigurationId.of("abcdef2"))
      srcs("pkg/Existing.java")
    }
    testBazel.sync { targets(first, second) }

    val storage = testBazel.project.targetStorage
    val expected = fileTargetEntries(storage.getTargetKeysForFile(existing), storage::getConfiguration)
    expected.size shouldBe 2

    val added = testBazel.writeFile("pkg/Added.java")
    val create = VFileCreateEvent(this, added.parent, added.name, false, null, null, emptyArray<ChildInfo>())
    timeoutRunBlocking {
      DefaultBazelFileEventProcessor(testBazel.project).enqueue(listOf(create)).await()
    }

    storage.getTargetsForFile(added) shouldBe listOf(first.key.label)
    fileTargetEntries(storage.getTargetKeysForFile(added), storage::getConfiguration) shouldContainExactlyInAnyOrder expected
  }
}
