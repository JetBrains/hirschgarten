package org.jetbrains.bazel.languages.starlark.globbing

import org.jetbrains.annotations.ApiStatus
import org.jetbrains.annotations.Nls
import org.jetbrains.bazel.languages.starlark.StarlarkBundle

/**
 * Validates glob patterns by the [glob rules](https://bazel.build/reference/be/functions#glob).
 */
@ApiStatus.Internal
object GlobPatternValidator {
  /**
   * Validates an include pattern as Bazel does.
   *
   * Bazel: `GlobValue.key`,
   * https://github.com/bazelbuild/bazel/blob/9.1.0/src/main/java/com/google/devtools/build/lib/skyframe/GlobValue.java
   *
   * @return the error message for an invalid pattern, or `null` for a valid pattern
   */
  @Nls
  fun validateInclude(pattern: String): String? {
    if ('?' in pattern) {
      return StarlarkBundle.message("annotator.glob.pattern.question.mark")
    }
    return validatePath(pattern)
  }

  /**
   * Validates an exclude pattern as Bazel does.
   * Bazel checks the path syntax of an exclude pattern only if the pattern has a wildcard and is not a head-tail pattern.
   *
   * Bazel: `UnixGlob.removeExcludes`,
   * https://github.com/bazelbuild/bazel/blob/9.1.0/src/main/java/com/google/devtools/build/lib/vfs/UnixGlob.java
   *
   * @return the error message for an invalid pattern, or `null` for a valid pattern
   */
  @Nls
  fun validateExclude(pattern: String): String? =
    if (isWildcardFree(pattern) || splitHeadTail(pattern) != null) null else validatePath(pattern)

  /**
   * Validates the path syntax of a pattern.
   *
   * Bazel: `UnixGlob.checkPatternForError`,
   * https://github.com/bazelbuild/bazel/blob/9.1.0/src/main/java/com/google/devtools/build/lib/vfs/UnixGlob.java
   *
   * @return the error message for an invalid pattern, or `null` for a valid pattern
   */
  @Nls
  fun validatePath(pattern: String): String? {
    if (pattern.isEmpty()) {
      return StarlarkBundle.message("annotator.glob.pattern.empty")
    }
    if (pattern[0] == '/') {
      return StarlarkBundle.message("annotator.glob.pattern.absolute")
    }
    for (segment in pattern.split('/')) {
      if (segment.isEmpty()) {
        return StarlarkBundle.message("annotator.glob.pattern.empty.segment")
      }
      if (segment == "." || segment == "..") {
        return StarlarkBundle.message("annotator.glob.pattern.illegal.segment", segment)
      }
      if (segment.contains("**") && segment != "**") {
        return StarlarkBundle.message("annotator.glob.pattern.recursive.wildcard")
      }
    }
    return null
  }

  /**
   * Returns `true` if the pattern has no `*` and no `?`.
   *
   * Bazel: `UnixGlob.isWildcardFree`,
   * https://github.com/bazelbuild/bazel/blob/9.1.0/src/main/java/com/google/devtools/build/lib/vfs/UnixGlob.java
   */
  fun isWildcardFree(pattern: String): Boolean = '*' !in pattern && '?' !in pattern

  /**
   * Splits a head-tail pattern into its head and its tail.
   * A head-tail pattern is a head, then `**`, a slash and `*`, then a tail.
   * The split uses the first occurrence, and the head and the tail must have no wildcard.
   *
   * Bazel: `UnixGlob.removeExcludes`,
   * https://github.com/bazelbuild/bazel/blob/9.1.0/src/main/java/com/google/devtools/build/lib/vfs/UnixGlob.java
   *
   * @return the head and the tail, or `null` for a pattern of another form
   */
  fun splitHeadTail(pattern: String): Pair<String, String>? {
    val position = pattern.indexOf(STAR_STAR_SLASH_STAR)
    if (position < 0) return null
    val head = pattern.substring(0, position)
    val tail = pattern.substring(position + STAR_STAR_SLASH_STAR.length)
    return if (isWildcardFree(head) && isWildcardFree(tail)) head to tail else null
  }

  private const val STAR_STAR_SLASH_STAR = "**/*"
}
