package org.jetbrains.bazel.bazelrunner

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.commons.BazelInfo
import org.jetbrains.bazel.commons.BazelRelease
import org.jetbrains.bazel.commons.FullBazelInfo
import org.jetbrains.bazel.commons.StarlarkTypeSemantics
import org.jetbrains.bazel.commons.orFallbackVersion
import org.jetbrains.bazel.commons.orFromBazelVersionFile
import org.jetbrains.bazel.config.BazelBackendBundle
import org.jetbrains.bazel.config.rootDir
import org.jetbrains.bazel.languages.projectview.projectView
import org.jetbrains.bazel.server.sync.isConfigurationSupportEnabled
import org.jetbrains.bazel.taskEvents.BazelTaskReportingService
import org.jetbrains.bsp.protocol.TaskId
import java.nio.file.Path
import java.nio.file.Paths

private const val RELEASE = "release"
private const val EXECUTION_ROOT = "execution_root"
private const val OUTPUT_BASE = "output_base"
private const val WORKSPACE = "workspace"
private const val BAZEL_BIN = "bazel-bin"
private const val STARLARK_SEMANTICS = "starlark-semantics"

/**
 * Gives the [BazelInfo] of a project. A test replaces this service to give a [BazelInfo] without Bazel.
 */
@ApiStatus.Internal
open class BazelInfoResolver(private val project: Project) {
  /**
   * Calls `bazel info` in the root directory of the project with its current project view.
   * A sync calls it and passes the result to `BazelServerConnection.runWithServer`.
   * [BazelTaskReportingService] gives the handler of the command events.
   *
   * `bazel info bazel-bin` drops the analysis cache of the Bazel server (BAZEL-2749).
   * Without [queryBazelBin], the result has an empty `bazel-bin`.
   */
  open suspend fun resolveBazelInfo(taskId: TaskId?, queryBazelBin: Boolean = true): BazelInfo {
    if (!TrustedProjects.isProjectTrusted(project))
      error(BazelBackendBundle.message("project.untrusted.bazel.not.run", project.name))

    val workspaceRoot = project.rootDir.toNioPath()
    val projectView = project.projectView()
    val taskEventsHandler = BazelTaskReportingService.getInstance(project).taskEventsHandler
    val bazelRunner = BazelRunner.create(project, taskEventsHandler, workspaceRoot, projectView)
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
    return parseBazelInfo(workspaceRoot, processResult.stdoutLines, processResult.stderrLines, queryBazelBin)
  }

  private fun parseBazelInfo(workspaceRoot: Path, stdoutLines: List<String>, stderrLines: List<String>, queryBazelBin: Boolean): BazelInfo {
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

    fun getInstance(project: Project): BazelInfoResolver = project.service()
  }
}
