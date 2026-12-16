// Copyright 2000-2025 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package org.jetbrains.bazel.build

import com.intellij.ide.starter.community.model.BuildType
import com.intellij.ide.starter.extended.ide.CacheRedirectorPublicIdeDownloader
import com.intellij.ide.starter.ide.InstalledIde
import com.intellij.ide.starter.ide.installer.StandardInstaller
import com.intellij.ide.starter.models.IdeInfo
import com.intellij.tools.ide.starter.product.idea.ultimate.IdeaUltimate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.intellij.build.BuildPaths.Companion.ULTIMATE_HOME
import org.jetbrains.intellij.build.VerifierIdeInfo
import org.jetbrains.intellij.build.createPluginVerifier
import org.jetbrains.intellij.build.dependencies.TeamCityHelper
import org.jetbrains.intellij.build.telemetry.block
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.net.URI
import java.nio.file.Path

private val KNOWN_ERRORS_FILE = ULTIMATE_HOME.resolve("plugins/bazel/integrationTests/compat/testData/known_errors.txt")

/** Check the candidate ZIP or build from source. Set BAZEL_PLUGIN_PLATFORM to select the stable IDEA line. */
@EnabledIfEnvironmentVariable(named = "BAZEL_PLUGIN_PLATFORM", matches = "[0-9]+")
class BazelPluginCompatibilityTest {
  companion object {
    private const val IDE_BUILD_NUMBER_PROPERTY = "bazel.plugin.compatibility.ide.build.number"
  }

  @Test
  fun `Bazel plugin IDE compatibility test`() {
    val ideBuildNumber = System.getenv("BAZEL_PLUGIN_COMPATIBILITY_IDE_BUILD_NUMBER")
      ?: System.getProperty(IDE_BUILD_NUMBER_PROPERTY)
      ?: latestRelease(System.getenv("BAZEL_PLUGIN_PLATFORM"))
    println("Checking IDEA IU-$ideBuildNumber")

    runBlocking(Dispatchers.Default) {
      val loggedErrors = mutableListOf<String>()

      val bazelPlugin = System.getenv("BAZEL_PLUGIN_COMPATIBILITY_PLUGIN_ZIP")
        ?.let { resolveProvidedBazelPluginZip(Path.of(it)) }
        ?: buildBazelPluginZip(
          outRootDir = ULTIMATE_HOME.resolve("out/bazel-plugin"),
          versions = parseBzlVersions(),
        )
      val installedIde = downloadIde(ideBuildNumber)

      val verifier = block("Downloading plugin verifier") {
        createPluginVerifier(errorHandler = { loggedErrors.add(it.trim()) })
      }

      val hasErrors = verifyBazelPluginCompatibility(
        verifier = verifier,
        offline = false,
        bazelPlugin = bazelPlugin,
        ide = VerifierIdeInfo(
          installationPath = installedIde.installationPath,
          productCode = installedIde.productCode,
          productBuild = installedIde.build,
        ),
      )

      if (hasErrors) {
        assertNoNewErrors(
          loggedErrors = loggedErrors,
          knownErrorsFile = KNOWN_ERRORS_FILE,
          failureContext = """
            Bazel plugin ${bazelPlugin.pluginVersion} is incompatible with IDEA Ultimate $ideBuildNumber.
            This indicates that API modifications have broken compatibility with the target IDE version.
          """.trimIndent(),
        )
      }
    }
  }

  private fun latestRelease(platform: String): String {
    val connection = URI("https://data.services.jetbrains.com/products/releases?code=IIU&type=release").toURL().openConnection()
    connection.connectTimeout = 15000
    connection.readTimeout = 30000
    val data = connection.getInputStream().bufferedReader().use { it.readText() }
    return Json.parseToJsonElement(data).jsonObject.getValue("IIU").jsonArray
      .map { it.jsonObject.getValue("build").jsonPrimitive.content }
      .filter { it.startsWith("$platform.") }
      .maxWithOrNull(compareBy({ it.substringAfter('.').substringBefore('.').toInt() }, { it.substringAfterLast('.').toInt() }))
      ?: error("No stable IDEA release for $platform")
  }

  private suspend fun downloadIde(buildNumber: String): InstalledIde {
    val ideInfo = IdeInfo.IdeaUltimate.copy(buildNumber = buildNumber, buildType = BuildType.RELEASE.type)
    return StandardInstaller(
      downloader = CacheRedirectorPublicIdeDownloader,
      customInstallersDownloadDirectory = TeamCityHelper.persistentCachePath,
    ).install(ideInfo).second
  }
}
