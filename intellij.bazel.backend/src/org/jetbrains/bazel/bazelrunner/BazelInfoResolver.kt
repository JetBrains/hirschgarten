package org.jetbrains.bazel.bazelrunner

import com.intellij.openapi.diagnostic.logger
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.commons.BazelInfo
import org.jetbrains.bazel.commons.BazelRelease
import org.jetbrains.bazel.commons.FullBazelInfo
import org.jetbrains.bazel.commons.StarlarkTypeSemantics
import org.jetbrains.bazel.commons.orFallbackVersion
import org.jetbrains.bazel.commons.orFromBazelVersionFile
import org.jetbrains.bazel.languages.projectview.ProjectView
import org.jetbrains.bazel.server.sync.isConfigurationSupportEnabled
import org.jetbrains.bsp.protocol.TaskId
import java.nio.file.Path
import java.nio.file.Paths

private const val RELEASE = "release"
private const val EXECUTION_ROOT = "execution_root"
private const val OUTPUT_BASE = "output_base"
private const val WORKSPACE = "workspace"
private const val BAZEL_BIN = "bazel-bin"
private const val STARLARK_SEMANTICS = "starlark-semantics"

@ApiStatus.Internal
class BazelInfoResolver(val workspaceRoot: Path) {
  /**
   * See https://youtrack.jetbrains.com/issue/BAZEL-2749
   * Querying bazel-bin destroys server cache, so this should be used only when necessary.
   */
  suspend fun resolveBazelInfo(bazelRunner: BazelRunner, projectView: ProjectView, taskId: TaskId?, queryBazelBin: Boolean): BazelInfo {
    val command =
      bazelRunner.buildBazelCommand(projectView) {
        info {
          options.addAll(listOf(RELEASE, EXECUTION_ROOT, OUTPUT_BASE, WORKSPACE, STARLARK_SEMANTICS))
          if (queryBazelBin)
            options.add(BAZEL_BIN)
        }
      }
    val processResult =
      bazelRunner
        .runBazelCommand(command, taskId)
        .waitAndGetResult()
    if (processResult.isNotSuccess)
      error(
        "Querying bazel info failed.\n" +
        "stdout: ${processResult.stdoutLines.joinToString("\n")}\n" +
        "stderr: ${processResult.stderrLines.joinToString("\n")}",
      )
    return parseBazelInfo(processResult.stdoutLines, processResult.stderrLines, queryBazelBin)
  }

  private fun parseBazelInfo(stdoutLines: List<String>, stderrLines: List<String>, queryBazelBin: Boolean): BazelInfo {
    val outputMap =
      stdoutLines
        .mapNotNull { line ->
          INFO_LINE_PATTERN.matchEntire(line)?.let { it.groupValues[1] to it.groupValues[2] }
        }.toMap()

    fun extract(name: String): String =
      outputMap[name]
      ?: error(
        "Failed to resolve $name from bazel info in $workspaceRoot. " +
        "Bazel Info output: '${stderrLines.joinToString("\n")}'",
      )

    val bazelReleaseVersion = BazelRelease.fromReleaseString(extract(RELEASE))
      .orFromBazelVersionFile(workspaceRoot)
      .orFallbackVersion()

    val reportedWorkspaceRoot = Paths.get(extract(WORKSPACE))
    if (reportedWorkspaceRoot != workspaceRoot) {
      log.error("Workspace path mismatch: given $workspaceRoot, Bazel reported $reportedWorkspaceRoot")
    }

    val starlarkSemantics = parseStarlarkSemantics(extract(STARLARK_SEMANTICS), bazelReleaseVersion)

    return FullBazelInfo(
      execRoot = Paths.get(extract(EXECUTION_ROOT)),
      outputBase = Paths.get(extract(OUTPUT_BASE)),
      workspaceRoot = workspaceRoot,
      bazelBin = if (queryBazelBin) Paths.get(extract(BAZEL_BIN)) else Path.of(""),
      release = bazelReleaseVersion,
      isBzlModEnabled = starlarkSemantics.isBzlModEnabled,
      isWorkspaceEnabled = starlarkSemantics.isWorkspaceEnabled,
      externalAutoloads = starlarkSemantics.externalAutoloads,
      isConfigurationSupportEnabled = bazelReleaseVersion.isConfigurationSupportEnabled,
      starlarkTypes = starlarkSemantics.starlarkTypes,
    )
  }

  private data class StarlarkSemantics(
    val isBzlModEnabled: Boolean,
    val isWorkspaceEnabled: Boolean,
    val externalAutoloads: List<String>,
    val starlarkTypes: StarlarkTypeSemantics,
  )

  // Idea taken from https://github.com/bazelbuild/bazel/issues/21303#issuecomment-2007628330
  private fun parseStarlarkSemantics(starlarkSemantics: String, bazelReleaseVersion: BazelRelease): StarlarkSemantics {
    val bazelMajor = bazelReleaseVersion.major
    val isBzlModEnabled = starlarkSemantics.findBoolean("enable_bzlmod") ?: (bazelMajor >= 7)
    val isWorkspaceEnabled = starlarkSemantics.findBoolean("enable_workspace") ?: (bazelMajor <= 7)
    val autoloadsDisabled = starlarkSemantics.findBoolean("incompatible_disable_autoloads_in_main_repo") ?: (bazelMajor >= 9)
    // https://github.com/bazelbuild/bazel/issues/23043
    // https://bazel.build/reference/command-line-reference#flag--incompatible_autoload_externally
    val externalAutoloads = when {
      autoloadsDisabled -> emptyList()
      else -> parseExternalAutoloads(starlarkSemantics) ?: defaultExternalAutoloads(bazelReleaseVersion)
    }
    val default = StarlarkTypeSemantics.default(bazelReleaseVersion)
    return StarlarkSemantics(
      isBzlModEnabled = isBzlModEnabled,
      isWorkspaceEnabled = isWorkspaceEnabled,
      externalAutoloads = externalAutoloads,
      starlarkTypes = when {
        StarlarkTypeSemantics.isDisabled(bazelReleaseVersion) -> default
        else -> StarlarkTypeSemantics(
          isTypeSyntaxEnabled = starlarkSemantics.findBoolean("experimental_starlark_type_syntax") ?: default.isTypeSyntaxEnabled,
          typesAllowedPaths = starlarkSemantics.findList("experimental_starlark_types") ?: default.typesAllowedPaths,
          isStaticTypeCheckingEnabled = starlarkSemantics.findBoolean(staticTypeCheckingFlag(bazelReleaseVersion))
                                        ?: default.isStaticTypeCheckingEnabled,
          isDynamicTypeCheckingEnabled = when {
            bazelReleaseVersion.major >= 10 -> starlarkSemantics
              .findBoolean("experimental_starlark_dynamic_type_checking")
              ?: default.isDynamicTypeCheckingEnabled
            else -> default.isDynamicTypeCheckingEnabled
          },
        )
      },
    )
  }

  private fun parseExternalAutoloads(starlarkSemantics: String): List<String>? =
    starlarkSemantics
      .findList("incompatible_autoload_externally")
      ?.map { it.trim().removePrefix("+").removePrefix("@") }
      ?.filter { it.isNotEmpty() }

  /** Bazel 9 has one checking flag. Bazel 10 splits it into a static flag and a dynamic flag. */
  private fun staticTypeCheckingFlag(bazelReleaseVersion: BazelRelease): String = when {
    bazelReleaseVersion.major >= 10 -> "experimental_starlark_static_type_checking"
    else -> "experimental_starlark_type_checking"
  }

  private fun defaultExternalAutoloads(bazelReleaseVersion: BazelRelease) = when (bazelReleaseVersion.major) {
    // Bazel 8 autoloads several rules by default to ease migration.
    // This can be turned off via e.g. --incompatible_autoload_externally=""
    8 -> listOf("rules_python", "rules_java", "rules_android")
    // Bazel 9 and higher will not autoload rules by default; Bazel 7 had bundled rules instead of autoloading.
    else -> emptyList()
  }

  private fun String.findBoolean(name: String): Boolean? =
    Regex("""(?<![\w+-])${Regex.escape(name)}=(true|false)\b""")
      .find(this)
      ?.groupValues
      ?.get(1)
      ?.toBooleanStrict()

  private fun String.findList(name: String): List<String>? =
    Regex("""(?<![\w+-])${Regex.escape(name)}=\[([^]]*)]""")
      .find(this)
      ?.groupValues
      ?.get(1)
      ?.split(',')
      ?.map { it.trim() }
      ?.filter { it.isNotEmpty() }

  companion object {
    private val INFO_LINE_PATTERN = "([\\w-]+): (.*)".toRegex()

    private val log = logger<BazelInfoResolver>()
  }
}
