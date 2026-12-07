package org.jetbrains.bazel.bazelrunner

import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.bazelrc.flags.KnownFlags

/**
 * Returns the output groups that Bazel requests for the top-level targets of a command with the effective [options].
 *
 * The options use the `--name=value` form of the BEP `optionsParsed` event.
 * Set [runTests] for `bazel test`, because a test command always requests the `default` output group.
 *
 * This follows `OutputGroupInfo.determineOutputGroups` of Bazel:
 * - When each `--output_groups` value has a `+` or `-` prefix, the result starts from the default output groups.
 *   The `--extra_default_output_groups` values are default output groups too.
 *   When one or more values have no prefix, the result starts from an empty set.
 * - Then each value in sequence changes the result: `-group` removes the group, and `+group` or `group` adds it.
 * - Unless `--norun_validations` is set, the validation output group is added last.
 *
 * The result does not contain the internal output groups of Bazel, which have the `_INTERNAL_` suffix.
 * With `--experimental_use_validation_aspect`, Bazel requests the validation outputs through such a group.
 * The result contains the validation output group in this case too.
 */
@ApiStatus.Internal
fun requestedOutputGroups(options: List<String>, runTests: Boolean = false): Set<String> {
  val outputGroups = listOptionValues(options, "output_groups")
  val groups = mutableSetOf<String>()
  if (outputGroups.all { it.startsWith("+") || it.startsWith("-") }) {
    groups += DEFAULT_OUTPUT_GROUP
    groups += listOptionValues(options, "extra_default_output_groups")
  }
  for (group in outputGroups) {
    when {
      group.startsWith("+") -> groups += group.substring(1)
      group.startsWith("-") -> groups -= group.substring(1)
      else -> groups += group
    }
  }
  if (KnownFlags.runValidations.lastValueIn(options) != false) {
    groups += VALIDATION_OUTPUT_GROUP
  }
  if (runTests) {
    groups += DEFAULT_OUTPUT_GROUP
  }
  return groups
}

private const val DEFAULT_OUTPUT_GROUP = "default"
private const val VALIDATION_OUTPUT_GROUP = "_validation"

/** Returns the values of all instances of the comma-separated list option [name], in sequence. */
private fun listOptionValues(options: List<String>, name: String): List<String> =
  options
    .filter { it.startsWith("--$name=") }
    .flatMap { it.removePrefix("--$name=").split(',') }
    .filter { it.isNotEmpty() }
