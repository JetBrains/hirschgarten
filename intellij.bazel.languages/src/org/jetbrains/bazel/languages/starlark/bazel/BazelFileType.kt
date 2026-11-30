package org.jetbrains.bazel.languages.starlark.bazel

import org.jetbrains.annotations.ApiStatus

@ApiStatus.Internal
enum class BazelFileType {
  BUILD,
  EXTENSION,
  MODULE,
  WORKSPACE,
  REPO,
  VENDOR
  ;

  companion object {
    fun ofFileName(name: String): BazelFileType = ofFileName.getOrDefault(name, EXTENSION)

    private val ofFileName =
      mapOf(
        "BUILD.bazel" to BUILD,
        "BUILD" to BUILD,
        "MODULE.bazel" to MODULE,
        "WORKSPACE.bazel" to WORKSPACE,
        "WORKSPACE" to WORKSPACE,
        "REPO.bazel" to REPO,
        "VENDOR.bazel" to VENDOR
      )
  }
}
