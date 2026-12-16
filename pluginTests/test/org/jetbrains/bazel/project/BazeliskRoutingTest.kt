package org.jetbrains.bazel.project

import com.intellij.openapi.util.SystemInfoRt
import com.intellij.testFramework.junit5.fixture.tempPathFixture
import com.intellij.util.system.CpuArch
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.BazelTestCaches
import org.jetbrains.bazel.test.framework.bazeliskFixture
import org.junit.jupiter.api.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

@BazelTestApplication
internal class BazeliskRoutingTest {
  private val projectRoot by tempPathFixture()
  private val bazelisk by bazeliskFixture()

  @Test
  fun `Starter uses Cache Redirector with an empty Bazelisk cache and an existing empty config`() {
    val projects = projectRoot.resolve("projects").createDirectories()
    val starter = projects.resolve("starter").createDirectories()
    starter.resolve(".bazeliskrc").writeText("")
    starter.resolve(".bazelversion").writeText("8.5.1")
    BazelTestCaches.configureBazeliskForProject(starter)
    assertDownloadUrl(starter, "https://cache-redirector.jetbrains.com/github.com/bazelbuild/bazel/releases/download", "8.5.1")
  }

  @Test
  fun `Starter preserves the Hirschgarten fork with an inherited official redirect`() {
    val projects = projectRoot.resolve("projects").createDirectories()
    projects.resolve(".bazeliskrc").writeText(
      "BAZELISK_BASE_URL=https://cache-redirector.jetbrains.com/github.com/bazelbuild/bazel/releases/download\n",
    )
    val hirschgarten = projects.resolve("hirschgarten").createDirectories()
    hirschgarten.resolve(".bazelversion").writeText("JetBrains/8.4.2-jb_20251001_81")
    BazelTestCaches.configureBazeliskForProject(hirschgarten)
    assertDownloadUrl(hirschgarten, "https://github.com/JetBrains/bazel/releases/download", "8.4.2-jb_20251001_81")
  }

  @Test
  fun `Starter preserves a project download configuration`() {
    val starter = projectRoot.resolve("starter").createDirectories()
    starter.resolve(".bazelversion").writeText("8.5.1")
    starter.resolve(".bazeliskrc").writeText("BAZELISK_BASE_URL=https://example.test/bazel\n")
    BazelTestCaches.configureBazeliskForProject(starter)
    assertDownloadUrl(starter, "https://example.test/bazel", "8.5.1")
  }

  @Test
  fun `Starter removes its official redirect when the project switches to a fork`() {
    val starter = projectRoot.resolve("starter").createDirectories()
    starter.resolve(".bazelversion").writeText("8.5.1")
    BazelTestCaches.configureBazeliskForProject(starter)
    starter.resolve(".bazelversion").writeText("JetBrains/8.4.2-jb_20251001_81")
    BazelTestCaches.configureBazeliskForProject(starter)
    assertDownloadUrl(starter, "https://github.com/JetBrains/bazel/releases/download", "8.4.2-jb_20251001_81")
  }

  @Test
  fun `the CLion fixture uses Cache Redirector with an empty Bazelisk cache`() {
    val clion = projectRoot.resolve("clion").createDirectories()
    clion.resolve(".bazelversion").writeText("9.2.0")
    BazelTestCaches.configureBazelCaches(
      clion, "clion/test_tree", projectRoot.resolve("out"), registries = emptyList(), useDownloaderConfig = true,
    )
    assertDownloadUrl(clion, "https://cache-redirector.jetbrains.com/github.com/bazelbuild/bazel/releases/download", "9.2.0")
  }

  @Test
  fun `the CLion fixture preserves the Hirschgarten fork`() {
    val clion = projectRoot.resolve("clion").createDirectories()
    clion.resolve(".bazelversion").writeText("JetBrains/8.4.2-jb_20251001_81")
    BazelTestCaches.configureBazelCaches(
      clion, "clion/test_tree", projectRoot.resolve("out"), registries = emptyList(), useDownloaderConfig = true,
    )
    assertDownloadUrl(clion, "https://github.com/JetBrains/bazel/releases/download", "8.4.2-jb_20251001_81")
  }

  /** Start Bazelisk with an empty cache. The local proxy records the destination without forwarding the download. */
  private fun assertDownloadUrl(workspace: Path, baseUrl: String, version: String) {
    val os = when {
      SystemInfoRt.isWindows -> "windows"
      SystemInfoRt.isMac -> "darwin"
      else -> "linux"
    }
    val arch = if (CpuArch.isArm64()) "arm64" else "x86_64"
    val extension = if (SystemInfoRt.isWindows) ".exe" else ""
    val expectedUrl = "$baseUrl/$version/bazel-$version-$os-$arch$extension"
    val home = projectRoot.resolve("home").createDirectories().toString()
    workspace.resolve("MODULE.bazel").writeText("")
    ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { proxy ->
      proxy.soTimeout = 10_000
      val process = ProcessBuilder(bazelisk.toString(), "--version").directory(workspace.toFile()).apply {
        environment().apply {
          keys.removeIf { it.startsWith("BAZELISK_") || it == "USE_BAZEL_VERSION" || it.equals("NO_PROXY", ignoreCase = true) }
          put("HOME", home)
          put("USERPROFILE", home)
          put("BAZELISK_HOME", workspace.resolve("empty-cache").toString())
          put("HTTPS_PROXY", "http://127.0.0.1:${proxy.localPort}")
        }
      }.start()
      try {
        proxy.accept().use { socket ->
          socket.soTimeout = 10_000
          assertThat(socket.getInputStream().bufferedReader().readLine()).startsWith("CONNECT ${URI(expectedUrl).host}:443 ")
          assertThat(process.errorStream.bufferedReader().readLine()).endsWith("Downloading $expectedUrl...")
        }
      }
      finally {
        process.destroyForcibly().waitFor()
      }
    }
  }
}
