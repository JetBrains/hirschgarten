package org.jetbrains.bazel.bazelrunner.params

import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.commons.constants.Constants.NAME
import org.jetbrains.bazel.commons.constants.Constants.VERSION

@ApiStatus.Internal
object BazelFlag {
  @JvmStatic fun runUnder(command: String): String = arg("run_under", command)

  @JvmStatic fun color(enabled: Boolean): String = yesNoArg("color", enabled)

  @JvmStatic fun uiEventFilters(filters: String): String = arg("ui_event_filters", filters)

  @JvmStatic fun keepGoing(): String = flag("keep_going")

  @JvmStatic fun skipIncompatibleExplicitTargets(): String = flag("skip_incompatible_explicit_targets")

  @JvmStatic fun noRunValidations(): String = flag("norun_validations")

  @JvmStatic fun javaTestDebug(): String = flag("java_debug")

  @JvmStatic fun outputGroups(groups: List<String>): String = arg("output_groups", groups.joinToString(","))

  @JvmStatic fun aspect(name: String): String = arg("aspects", name)

  @JvmStatic fun buildManualTests(): String = flag("build_manual_tests")

  // Use file:// uri scheme for output paths in the build events.
  @JvmStatic fun buildEventBinaryPathConversion(enabled: Boolean): String =
    arg(
      "build_event_binary_file_path_conversion",
      enabled.toString(),
    )

  @JvmStatic fun curses(enabled: Boolean): String = yesNoArg("curses", enabled)

  @JvmStatic fun enableWorkspace(enabled: Boolean = true): String = arg("enable_workspace", enabled.toString())

  @JvmStatic fun testOutputAll(): String = arg("test_output", "all")

  @JvmStatic fun testOutputStreamed(): String = arg("test_output", "streamed")

  @JvmStatic fun device(device: String): String = arg("device", device)

  @JvmStatic fun start(startType: String): String = arg("start", startType)

  @JvmStatic fun adb(adbPath: String): String = arg("adb", adbPath)

  @JvmStatic fun testFilter(filterExpression: String): String = arg("test_filter", filterExpression)

  @JvmStatic fun toolTag(): String = arg("tool_tag", "$NAME:$VERSION")

  @JvmStatic fun starlarkDebug(): String = flag("experimental_skylark_debug")

  @JvmStatic fun starlarkDebugPort(port: Int): String = arg("experimental_skylark_debug_server_port", port.toString())

  @JvmStatic fun noBuild(): String = flag("nobuild")

  @JvmStatic fun combinedReportLcov(): String = arg("combined_report", "lcov")

  @JvmStatic fun instrumentationFilter(filter: String): String = arg("instrumentation_filter", filter)

  @JvmStatic fun checkVisibility(enabled: Boolean): String = arg("check_visibility", enabled.toString())

  @JvmStatic fun orderOutput(enabled: Boolean): String = yesNoArg("order_output", enabled)

  @JvmStatic fun universeScope(scope: String): String = arg("universe_scope", scope)

  @JvmStatic fun consistentLabels(enabled: Boolean): String = arg("consistent_labels", enabled.toString())

  @JvmStatic
  fun buildEventBinaryFile(file: String): String = arg("build_event_binary_file", file)

  @JvmStatic
  fun buildEventBinaryFileWait(): String = arg("build_event_binary_file_upload_mode", "wait_for_upload_complete")

  /**
   * https://bazel.build/reference/command-line-reference#flag--target_pattern_file
   */
  @JvmStatic
  fun targetPatternFile(file: String): String = arg("target_pattern_file", file)

  @JvmStatic
  fun queryFile(file: String): String = arg("query_file", file)

  @JvmStatic
  fun remoteDownloadOutputsTopLevel(): String = arg("remote_download_outputs", "toplevel")

  @JvmStatic
  fun remoteDownloadOutputsAll(): String = arg("remote_download_outputs", "all")

  @JvmStatic
  fun remoteDownloadRegex(pattern: String): String = arg("remote_download_regex", pattern)

  private fun yesNoArg(name: String, enable: Boolean) = arg(name, if (enable) "yes" else "no")

  private fun arg(name: String, value: String) = String.format("--%s=%s", name, value)

  private fun flag(name: String) = "--$name"

  object OutputFormat {
    @JvmStatic fun label(): String = outputFlag("label")
    @JvmStatic fun json(): String = outputFlag("json")
    @JvmStatic fun xml(): String = outputFlag("xml")
    @JvmStatic fun proto(): String = outputFlag("proto")
    @JvmStatic fun streamed_proto(): String = outputFlag("streamed_proto")

    private fun outputFlag(format: String) = arg("output", format)
  }
}
