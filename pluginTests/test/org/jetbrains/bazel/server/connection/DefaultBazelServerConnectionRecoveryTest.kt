package org.jetbrains.bazel.server.connection

import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.NioFiles
import com.intellij.testFramework.ExtensionTestUtil
import com.intellij.testFramework.common.timeoutRunBlocking
import com.intellij.testFramework.junit5.TestDisposable
import com.intellij.testFramework.junit5.fixture.projectFixture
import com.intellij.testFramework.junit5.fixture.tempPathFixture
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.commons.constants.Constants
import org.jetbrains.bazel.project.BazelProjectFixtures.initializeBazelProject
import org.jetbrains.bazel.server.connection
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.testproject.testProjectBazelInfo
import org.jetbrains.bazel.workspace.BazelExecutableProvider
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.seconds

@BazelTestApplication
internal class DefaultBazelServerConnectionRecoveryTest {
  private val projectDir = tempPathFixture()
  private val project by projectFixture(projectDir, openAfterCreation = false)

  @Test
  fun `recreates dot bazelbsp directory after deletion`(@TestDisposable disposable: Disposable): Unit =
    timeoutRunBlocking(timeout = 30.seconds) {
      val root = projectDir.get()
      root.resolve(Constants.MODULE_BAZEL_FILE_NAME).writeText("")
      initializeBazelProject(project, root)
      ExtensionTestUtil.maskExtensions(
        BazelExecutableProvider.ep,
        listOf(object : BazelExecutableProvider {
          override suspend fun computeBazelExecutable(project: Project): Path = root.resolve("bazel")
        }),
        disposable,
      )

      val bazelInfo = testProjectBazelInfo(workspaceRoot = root)
      val dotBazelBsp = root.resolve(Constants.DOT_BAZELBSP_DIR_NAME)
      val gitIgnore = dotBazelBsp.resolve(".gitignore")
      val buildFile = dotBazelBsp.resolve(Constants.defaultBuildFileName())

      project.connection.runWithServer(bazelInfo = bazelInfo) {}
      gitIgnore.exists() shouldBe true
      buildFile.exists() shouldBe true

      NioFiles.deleteRecursively(dotBazelBsp)
      dotBazelBsp.exists() shouldBe false

      project.connection.runWithServer(bazelInfo = bazelInfo) {}
      gitIgnore.exists() shouldBe true
      buildFile.exists() shouldBe true
    }
}
