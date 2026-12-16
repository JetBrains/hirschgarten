package org.jetbrains.bazel.redcodes

import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.sync.ProjectSyncCompletionResult
import org.jetbrains.bazel.sync.status.SyncStatusService
import org.jetbrains.bazel.target.allTargetInfos
import org.jetbrains.bazel.target.isWorkspace
import org.jetbrains.bazel.target.targetStorage
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelSyncCodeInsightFixture
import org.jetbrains.bazel.test.framework.checkHighlighting
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS

@BazelTestApplication
@EnabledOnOs(OS.LINUX)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
internal class FilegroupTest {
  private val fixture by bazelSyncCodeInsightFixture("redcodes/filegroup", buildProject = true, projectView = ".projectview")

  @Test
  fun testSyncSucceededWithoutWarnings() {
    val outcome = fixture.project.service<SyncStatusService>().status.value.lastOutcome
    outcome?.completionResult shouldBe ProjectSyncCompletionResult.SUCCESS
  }

  @Test
  fun testHighlightingThroughFilegroup() = runBlocking(Dispatchers.Default) {
    withContext(Dispatchers.EDT) {
      fixture.checkHighlighting("Hello.java")
    }
  }

  @Test
  fun testTargetsAndExecutability() {
    val targetStorage = fixture.project.targetStorage
    val repoMapping = targetStorage.repoMapping()
    val workspaceTargets = targetStorage.allTargetInfos()
      .filter { it.isWorkspace(repoMapping) }

    val targetsWithRunnability = workspaceTargets
      .associate { it.id to it.kind.isExecutable }
    targetsWithRunnability shouldBe mapOf(
      Label.parse("//:greet_java") to false,
      Label.parse("//:srcs") to false,
      Label.parse("//:greet") to false,
      Label.parse("//:hello") to true,
      Label.parse("//:will_not_build") to false,
      Label.parse("//:badsrcs") to false,
    )
  }
}
