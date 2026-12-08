package org.jetbrains.bazel.server.connection

import com.intellij.testFramework.common.timeoutRunBlocking
import com.intellij.testFramework.junit5.fixture.projectFixture
import com.intellij.testFramework.junit5.fixture.tempPathFixture
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.kotest.matchers.types.shouldNotBeSameInstanceAs
import kotlinx.coroutines.Dispatchers
import org.jetbrains.bazel.bazelrunner.BazelInfoResolver
import org.jetbrains.bazel.commons.BazelInfo
import org.jetbrains.bazel.config.rootDir
import org.jetbrains.bazel.server.connection
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelSyncCodeInsightFixture
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import kotlin.time.Duration.Companion.minutes

@BazelTestApplication
internal class DefaultBazelServerConnectionLifecycleTest {
  private val projectFixture = projectFixture(openAfterCreation = true)
  private val tempDir = tempPathFixture()
  private val fixture by bazelSyncCodeInsightFixture(projectFixture, tempDir)

  private val connection get() = fixture.project.connection

  private suspend fun resolveBazelInfo(): BazelInfo = BazelInfoResolver.getInstance(fixture.project).resolveBazelInfo(taskId = null)

  @Test
  fun `each call gets a new server`(): Unit = timeoutRunBlocking(timeout = 10.minutes, context = Dispatchers.Default) {
    fixture.copyBazelTestProject("redcodes/partial_sync")

    connection.runWithServer { it } shouldNotBeSameInstanceAs connection.runWithServer { it }
  }

  @Test
  fun `servers with the same output base share the hard links`(): Unit =
    timeoutRunBlocking(timeout = 10.minutes, context = Dispatchers.Default) {
      fixture.copyBazelTestProject("redcodes/partial_sync")
      val bazelInfo = resolveBazelInfo()
      val hardLinks = connection.runWithServer(bazelInfo = bazelInfo) { it.outFileHardLinks }

      connection.runWithServer(bazelInfo = bazelInfo) { it.outFileHardLinks } shouldBeSameInstanceAs hardLinks
      val otherOutputBase = bazelInfo.toFullBazelInfo().copy(outputBase = bazelInfo.outputBase.resolveSibling("other-output-base"))
      connection.runWithServer(bazelInfo = otherOutputBase) { it.outFileHardLinks } shouldNotBeSameInstanceAs hardLinks
    }

  private fun appendToBazelrc(line: String) {
    Files.writeString(
      fixture.project.rootDir.toNioPath().resolve(".bazelrc"),
      "\n$line\n",
      StandardOpenOption.CREATE,
      StandardOpenOption.APPEND,
    )
  }

  @Test
  fun `server without a workspace snapshot calls bazel info`(): Unit =
    timeoutRunBlocking(timeout = 10.minutes, context = Dispatchers.Default) {
      fixture.copyBazelTestProject("redcodes/partial_sync")
      appendToBazelrc("build --compilation_mode=dbg")

      connection.runWithServer { it.bazelInfo }.bazelBin.toString() shouldContain "-dbg"
    }

  @Test
  fun `server without a workspace snapshot takes the bazel info of the last server`(): Unit =
    timeoutRunBlocking(timeout = 10.minutes, context = Dispatchers.Default) {
      fixture.copyBazelTestProject("redcodes/partial_sync")
      val firstBazelInfo = connection.runWithServer { it.bazelInfo.toFullBazelInfo() }
      firstBazelInfo.bazelBin.toString() shouldNotContain "-dbg"
      appendToBazelrc("build --compilation_mode=dbg")

      resolveBazelInfo().bazelBin.toString() shouldContain "-dbg"
      connection.runWithServer { it.bazelInfo.toFullBazelInfo() } shouldBe firstBazelInfo
    }

  @Test
  fun `server gets the bazel info that the caller passes`(): Unit =
    timeoutRunBlocking(timeout = 10.minutes, context = Dispatchers.Default) {
      fixture.copyBazelTestProject("redcodes/partial_sync")
      val bazelInfo = resolveBazelInfo().toFullBazelInfo().copy(bazelBin = Path.of("passed-bazel-bin"))

      connection.runWithServer(bazelInfo = bazelInfo) { it.bazelInfo.toFullBazelInfo() } shouldBe bazelInfo
    }

  @Test
  fun `server takes the bazel info of the workspace snapshot and does not see a bazelrc change`(): Unit =
    timeoutRunBlocking(timeout = 10.minutes, context = Dispatchers.Default) {
      fixture.copyBazelTestProject("redcodes/partial_sync")
      fixture.performBazelSync()
      val syncBazelInfo = connection.runWithServer { it.bazelInfo.toFullBazelInfo() }
      syncBazelInfo.bazelBin shouldBe resolveBazelInfo().bazelBin
      syncBazelInfo.bazelBin.toString() shouldNotContain "-dbg"
      appendToBazelrc("build --compilation_mode=dbg")

      resolveBazelInfo().bazelBin.toString() shouldContain "-dbg"
      connection.runWithServer { it.bazelInfo.toFullBazelInfo() } shouldBe syncBazelInfo
    }
}
