package org.jetbrains.bazel.bazelrunner

import com.intellij.testFramework.junit5.fixture.tempPathFixture
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.util.concurrent.TimeUnit

/**
 * Bazel writes cursor moves to stderr, and the program of a `bazel run` writes to stdout.
 * A terminal shows both in the order they were written only if they come as one stream.
 */
@BazelTestApplication
@DisabledOnOs(OS.WINDOWS)
internal class BazelPtyOutputOrderTest {

  private val workspaceRoot by tempPathFixture()

  @ParameterizedTest
  @ValueSource(strings = ["run", "build", "test", "coverage"])
  fun `a PTY command gives its stderr in its stdout in the order of the writes`(kind: String) {
    val descriptor = createCommand(kind).apply { enablePty = true }.buildExecutionDescriptor()
    val process = BazelProcessLauncherProvider
      .getInstance()
      .createBazelProcessLauncher(workspaceRoot, emptyMap())
      .launchProcess(descriptor.copy(command = listOf("/bin/sh", "-c", "printf bazel >&2; printf program")))

    val stdout = process.inputStream.bufferedReader().readText()
    val stderr = process.errorStream.bufferedReader().readText()
    process.waitFor(30, TimeUnit.SECONDS) shouldBe true
    descriptor.finishCallback()

    stdout shouldBe "bazelprogram"
    stderr shouldBe ""
  }

  private fun createCommand(kind: String): BazelCommand = when (kind) {
    "run" -> BazelCommand.Run("bazel", Label.parse("//:program"))
    "build" -> BazelCommand.Build("bazel")
    "test" -> BazelCommand.Test("bazel")
    "coverage" -> BazelCommand.Coverage("bazel")
    else -> error("Unknown command kind: $kind")
  }
}
