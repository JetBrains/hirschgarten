// Copyright 2014 The Bazel Authors. All rights reserved.
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//    http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package org.jetbrains.bazel.languages.starlark.globbing

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.checkCanceled
import com.intellij.openapi.progress.runBlockingCancellable
import com.intellij.openapi.project.ProjectLocator
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.isFile
import com.intellij.platform.ide.progress.ModalTaskOwner
import com.intellij.platform.ide.progress.TaskCancellation
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import com.intellij.util.concurrency.annotations.RequiresBlockingContext
import com.intellij.util.containers.tail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import java.util.concurrent.ConcurrentHashMap
import java.util.function.Predicate
import java.util.regex.Pattern

/**
 * Implementation of a subset of UNIX-style file globbing, expanding "*" and "?" as wildcards, but
 * not [a-z] ranges.
 *
 * `**` gets special treatment in include patterns. If it is used as a complete path
 * segment it matches the filenames in subdirectories recursively.
 *
 * Largely copied from old Bazel plugin's UnixGlob.java, which follows Bazel's `UnixGlob`:
 * https://github.com/bazelbuild/bazel/blob/9.1.0/src/main/java/com/google/devtools/build/lib/vfs/UnixGlob.java
 */
@ApiStatus.Internal
class StarlarkGlob private constructor(
  private val base: VirtualFile,
  private val patterns: List<List<String>>,
  private val excludes: List<ExcludePattern>,
  private val excludeDirectories: Boolean,
  private val pathFilter: Predicate<VirtualFile>,
) {

  private val cache: ConcurrentHashMap<String, Pattern> = createCache()

  /**
   * Checks if given file matches the glob pattern.
   */
  fun match(file: VirtualFile): Boolean {
    if (file.isDirectory && (excludeDirectories || !pathFilter.test(file))) return false
    val relativePath = VfsUtil.getRelativePath(file, base)
                       ?: return false // relative path is null when file is not under base

    var subDir = base
    for (segment in relativePath.split("/").dropLast(1)) {
      subDir = subDir.findChild(segment) ?: return false
      if (!pathFilter.test(subDir))
        return false
    }

    return match(relativePath, file.isDirectory)
  }

  /**
   * Checks if the given relative path matches the glob pattern.
   *
   * @param isDirectory `true` if the path is a directory, so that a trailing `**` can match zero segments after it
   */
  fun match(relativePath: String, isDirectory: Boolean = false): Boolean {
    // The empty path is the package directory, and a glob does not match it:
    // `GlobFunctionWithMultipleRecursiveFunctions.compute`, https://github.com/bazelbuild/bazel/blob/9.1.0/src/main/java/com/google/devtools/build/lib/skyframe/GlobFunctionWithMultipleRecursiveFunctions.java
    if (relativePath.isEmpty()) return false
    val segments = relativePath.split('/')
    return patterns.any { include -> includeMatches(include, segments, isDirectory, cache) } && !isExcluded(relativePath)
  }

  private fun isExcluded(relativePath: String): Boolean = excludes.any { it.matches(relativePath, cache) }

  /**
   * Executes the glob.
   */
  @RequiresBlockingContext
  fun execute(): List<VirtualFile> {
    if (!base.exists() || patterns.isEmpty()) {
      return emptyList()
    }

    // If called on EDT, use modal progress to avoid freezing the UI completely.
    if (ApplicationManager.getApplication().isDispatchThread) {
      val project = ProjectLocator.getInstance().guessProjectForFile(base)
      val owner = project?.let { ModalTaskOwner.project(it) } ?: ModalTaskOwner.guess()
      return runWithModalProgressBlocking(
        owner,
        StarlarkBundle.message("progress.globbing"),
        TaskCancellation.cancellable(),
      ) {
        executeSuspend()
      }
    }

    return runBlockingCancellable {
      executeSuspend()
    }
  }

  suspend fun executeSuspend(): List<VirtualFile> {
    if (!base.exists() || patterns.isEmpty()) {
      return emptyList()
    }
    checkCanceled()

    val included = GlobVisitor(excludeDirectories, pathFilter)
      .globAsync(base, patterns)

    // Bazel matches the exclude patterns against the paths of the results, not against the file system:
    // `UnixGlob.removeExcludes`, https://github.com/bazelbuild/bazel/blob/9.1.0/src/main/java/com/google/devtools/build/lib/vfs/UnixGlob.java
    return included
      .filterNot { file -> VfsUtil.getRelativePath(file, base)?.let(::isExcluded) == true }
      .sortedBy { it.path }
  }

  /**
   * GlobVisitor executes a glob using parallelism, which is useful when the glob() requires many
   * readdir() calls on high latency filesystems.
   */
  private inner class GlobVisitor(
    private val excludeDirectories: Boolean,
    private val dirPred: Predicate<VirtualFile>,
  ) {
    private val results: MutableSet<VirtualFile> = ConcurrentHashMap.newKeySet()

    /**
     * Performs wildcard globbing: returns the sorted list of filenames that match any of `patterns` relative to `base`. Directories are traversed if and only if they match
     * `dirPred`. The predicate is also called for the root of the traversal.
     *
     *
     * Patterns may include "*" and "?", but not "[a-z]".
     *
     *
     * `**` gets special treatment in include patterns. If it is used as a complete
     * path segment it matches the filenames in subdirectories recursively.
     */
    suspend fun globAsync(
      base: VirtualFile,
      patterns: Collection<List<String>>,
    ): Set<VirtualFile> {
      val baseIsDirectory = base.isDirectory

      // We do a dumb loop, even though it will likely duplicate work
      // (e.g., readdir calls). In order to optimize, we would need
      // to keep track of which patterns shared sub-patterns and which did not
      // (for example consider the glob [*/*.java, sub/*.java, */*.txt]).
      return coroutineScope {
        patterns.forEach { splitPattern ->
          launch {
            reallyGlob(
              base,
              baseIsDirectory,
              splitPattern,
              0,
            )
          }
        }
        results
      }
    }

    /**
     * Expressed in Haskell:
     *
     * <pre>
     * reallyGlob base []     = { base }
     * reallyGlob base [x:xs] = union { reallyGlob(f, xs) | f results "base/x" }
    </pre> *
     */
    suspend fun CoroutineScope.reallyGlob(
      base: VirtualFile,
      baseIsDirectory: Boolean,
      patternParts: List<String>,
      idx: Int,
    ) {
      checkCanceled()
      if (baseIsDirectory && !dirPred.test(base) ) {
        return
      }

      if (idx == patternParts.size) { // Base case.
        // A recursive glob does not match the package directory:
        // `GlobFunctionWithMultipleRecursiveFunctions.compute`, https://github.com/bazelbuild/bazel/blob/9.1.0/src/main/java/com/google/devtools/build/lib/skyframe/GlobFunctionWithMultipleRecursiveFunctions.java
        if (!(excludeDirectories && baseIsDirectory) && base != this@StarlarkGlob.base) {
          results.add(base)
        }
        return
      }

      if (!baseIsDirectory) {
        // Nothing to find here.
        return
      }

      val pattern = patternParts[idx]

      // ** is special: it can match nothing at all.
      // For example, x/** matches x, **/y matches y, and x/**/y matches x/y.
      if ("**" == pattern) {
        launch {
          reallyGlob(
            base,
            baseIsDirectory,
            patternParts,
            idx + 1,
          )
        }
      }

      if (!pattern.contains("*") && !pattern.contains("?")) {
        checkCanceled()
        val child = base.findChild(pattern) ?: return
        val childIsDir = child.isDirectory
        val childIsFile = child.isFile
        if (!childIsDir && !childIsFile) {
          // The file is a dangling symlink, fifo, does not exist, etc.
          return
        }
        launch {
          reallyGlob(
            child,
            childIsDir,
            patternParts,
            idx + 1,
          )
        }
        return
      }

      val children = getChildren(base) ?: return

      for (child in children) {
        checkCanceled()

        val childName = child.name
        val childIsDir = child.isDirectory

        if ("**" == pattern && childIsDir) {
          // Recurse without shifting the pattern.
          launch {
            reallyGlob(
              child,
              childIsDir,
              patternParts,
              idx,
            )
          }
        }
        if (partMatches(pattern, childName, cache)) {
          // Recurse and consume one segment of the pattern.
          if (childIsDir) {
            launch {
              reallyGlob(
                child,
                childIsDir,
                patternParts,
                idx + 1,
              )
            }
          }
          else {
            // Instead of using an async call, just repeat the base case above.
            if (idx + 1 == patternParts.size) {
              results.add(child)
            }
          }
        }
      }
    }

    fun getChildren(file: VirtualFile?): Array<VirtualFile>? = file?.children
  }

  /** Builder class for UnixGlob.  */
  class Builder(private val base: VirtualFile) {
    private val patterns: MutableList<String> = ArrayList()
    private val excludes: MutableList<String> = ArrayList()
    private var excludeDirectories = true
    private var pathFilter: Predicate<VirtualFile> = Predicate { true }

    /**
     * Adds a pattern to include to the glob builder.
     *
     *
     * For a description of the syntax of the patterns, see [StarlarkGlob].
     */
    @Suppress("unused")
    fun addPattern(pattern: String): Builder {
      this.patterns.add(pattern)
      return this
    }

    /**
     * Adds a pattern to include to the glob builder.
     *
     *
     * For a description of the syntax of the patterns, see [StarlarkGlob].
     */
    fun addPatterns(patterns: Collection<String>): Builder {
      this.patterns.addAll(patterns)
      return this
    }

    /**
     * Adds patterns to exclude from the results to the glob builder.
     *
     *
     * For a description of the syntax of the patterns, see [StarlarkGlob].
     */
    fun addExcludes(excludes: Collection<String>): Builder {
      this.excludes.addAll(excludes)
      return this
    }

    /** If set to true, directories are not returned in the glob result.  */
    fun setExcludeDirectories(excludeDirectories: Boolean): Builder {
      this.excludeDirectories = excludeDirectories
      return this
    }

    /**
     * If set, the given predicate is called for every directory encountered. If it returns false,
     * the corresponding item is not returned in the output and directories are not traversed
     * either.
     *
     * The predicate must be pure and fast, and it must not access PSI, indexes or other APIs
     * that require a read action. It should only use VFS-level information available from
     * {@link com.intellij.openapi.vfs.VirtualFile}.
     */
    fun setDirectoryFilter(pathFilter: Predicate<VirtualFile>): Builder {
      this.pathFilter = pathFilter
      return this
    }

    /**
     * Constructs the glob of this builder.
     *
     * The glob skips each include pattern and each exclude pattern that Bazel rejects.
     * [org.jetbrains.bazel.languages.starlark.annotation.StarlarkGlobAnnotator] reports these patterns.
     */
    fun build(): StarlarkGlob {
      val splitIncludes = patterns.filter { GlobPatternValidator.validateInclude(it) == null }.map { it.split('/') }
      return StarlarkGlob(base, splitIncludes, excludes.mapNotNull(ExcludePattern::of), excludeDirectories, pathFilter)
    }
  }

  companion object {
    /** Calls [matches(pattern, str, null)][.matches]  */
    fun partMatches(pattern: String, str: String): Boolean =
        partMatches(pattern, str, null)

    /**
     * Checks if the pattern matches the path by segments.
     * [partMatches] compares each segment, also a segment without a wildcard.
     *
     * Bazel: `UnixGlob.matchesPattern`,
     * https://github.com/bazelbuild/bazel/blob/9.1.0/src/main/java/com/google/devtools/build/lib/vfs/UnixGlob.java
     */
    fun patternMatches(
      patternParts: List<String>,
      path: String,
      matchMode: MatchMode,
      patternCache: ConcurrentHashMap<String, Pattern>?,
    ): Boolean = segmentsMatch(patternParts, path.split('/'), 0, 0, matchMode, lastIsDirectory = true) { pattern, segment ->
      partMatches(pattern, segment, patternCache)
    }

    /**
     * Checks if the include pattern matches the path by segments, as the traversal of the file system does.
     * The traversal finds a segment without a wildcard by its exact name, so that segment has no regex rules.
     * The traversal stops at a file, so a `**` matches zero segments after the last segment only for a directory.
     *
     * Bazel: `UnixGlob.GlobVisitor.reallyGlob`,
     * https://github.com/bazelbuild/bazel/blob/9.1.0/src/main/java/com/google/devtools/build/lib/vfs/UnixGlob.java
     */
    private fun includeMatches(
      patternParts: List<String>,
      pathSegments: List<String>,
      isDirectory: Boolean,
      patternCache: ConcurrentHashMap<String, Pattern>?,
    ): Boolean = segmentsMatch(patternParts, pathSegments, 0, 0, MatchMode.EXACT, isDirectory) { pattern, segment ->
      if (GlobPatternValidator.isWildcardFree(pattern)) pattern == segment else partMatches(pattern, segment, patternCache)
    }

    private fun segmentsMatch(
      pattern: List<String>,
      path: List<String>,
      i: Int,
      j: Int,
      matchMode: MatchMode,
      lastIsDirectory: Boolean,
      segmentMatches: (String, String) -> Boolean,
    ): Boolean {
      if (i == pattern.size) {
        return matchMode == MatchMode.PREFIX || j == path.size
      }
      // `**` matches zero or more segments.
      // After a file, `**` can match no segment, and `**` can take the file only as the last pattern part.
      if (pattern[i] == "**") {
        val afterFile = j == path.size && !lastIsDirectory
        if (!afterFile && segmentsMatch(pattern, path, i + 1, j, matchMode, lastIsDirectory, segmentMatches)) return true
        if (j == path.size) return false
        if (j + 1 == path.size && !lastIsDirectory) return i + 1 == pattern.size
        return segmentsMatch(pattern, path, i, j + 1, matchMode, lastIsDirectory, segmentMatches)
      }
      if (j == path.size) {
        return false
      }
      return segmentMatches(pattern[i], path[j]) &&
             segmentsMatch(pattern, path, i + 1, j + 1, matchMode, lastIsDirectory, segmentMatches)
    }

    /**
     * Returns whether `str` matches the glob pattern `pattern`. This method may use the
     * `patternCache` to speed up the matching process.
     *
     * @param pattern a glob pattern
     * @param str the string to match
     * @param patternCache a cache from patterns to compiled Pattern objects, or `null` to skip
     * caching
     */
    private fun partMatches(
      pattern: String,
      str: String,
      patternCache: ConcurrentHashMap<String, Pattern>?,
    ): Boolean {
      if (pattern.isEmpty() || str.isEmpty()) {
        return false
      }

      // Common case: **
      if (pattern == "**") {
        return true
      }

      // Common case: *
      if (pattern == "*") {
        return true
      }

      // If a filename starts with '.', this char must be matched explicitly.
      if (str[0] == '.' && pattern[0] != '.') {
        return false
      }

      // Common case: *.xyz
      if (pattern[0] == '*' && pattern.lastIndexOf('*') == 0) {
        return str.endsWith(pattern.substring(1))
      }
      // Common case: xyz*!!
      val lastIndex = pattern.length - 1
      // The first clause of this if statement is unnecessary, but is an
      // optimization--charAt runs faster than indexOf.!!!!
      if (pattern[lastIndex] == '*' && pattern.indexOf('*') == lastIndex) {
        return str.startsWith(pattern.substring(0, lastIndex))
      }

      val regex = patternCache?.getOrPut(pattern) { makePatternFromWildcard(pattern) } ?: makePatternFromWildcard(pattern)
      return regex.matcher(str).matches()
    }

    /**
     * Returns a regular expression implementing a matcher for "pattern", in which "*" and "?" are
     * wildcards.
     *
     *
     * e.g. "foo*bar?.java" -> "foo.*bar.\\.java"
     */
    private fun makePatternFromWildcard(pattern: String): Pattern {
      val regexp = StringBuilder()
      var i = 0
      val len = pattern.length
      while (i < len) {
        when (val c = pattern[i]) {
          '*' -> {
            var toIncrement = 0
            if (len > i + 1 && pattern[i + 1] == '*') {
              // The pattern '**' is interpreted to match 0 or more directory separators, not 1 or
              // more. We skip the next * and then find a trailing/leading '/' and get rid of it.
              toIncrement = 1
              if (len > i + 2 && pattern[i + 2] == '/') {
                // We have '**/' -- skip the '/'.
                toIncrement = 2
              }
              else if (len == i + 2 && i > 0 && pattern[i - 1] == '/') {
                // We have '/**' -- remove the '/'.
                regexp.delete(regexp.length - 1, regexp.length)
              }
            }
            regexp.append(".*")
            i += toIncrement
          }

          '?' -> regexp.append('.')
          '^', '$', '|', '+', '{', '}', '[', ']', '\\', '.' -> {
            regexp.append('\\')
            regexp.append(c)
          }

          // Bazel drops parentheses, so `*foo (bar)*` matches `foo bar`, and an unpaired parenthesis is no error:
          // `UnixGlob.makePatternFromWildcard`, https://github.com/bazelbuild/bazel/blob/9.1.0/src/main/java/com/google/devtools/build/lib/vfs/UnixGlob.java
          '(', ')' -> {}

          else -> regexp.append(c)
        }
        i++
      }
      return Pattern.compile(regexp.toString())
    }

    fun forPath(path: VirtualFile): Builder = Builder(path)

    fun createCache(): ConcurrentHashMap<String, Pattern> = ConcurrentHashMap()

  }

  /**
   * How [patternMatches] compares a pattern with a path.
   *
   * Bazel: `UnixGlob.MatchMode`,
   * https://github.com/bazelbuild/bazel/blob/9.1.0/src/main/java/com/google/devtools/build/lib/vfs/UnixGlob.java
   */
  enum class MatchMode {
    /** The pattern matches the whole path. */
    EXACT,

    /** The pattern matches a prefix of the path. */
    PREFIX,
  }

  /**
   * An exclude pattern in one of the three forms that Bazel matches in different ways.
   *
   * Bazel: `UnixGlob.removeExcludes`,
   * https://github.com/bazelbuild/bazel/blob/9.1.0/src/main/java/com/google/devtools/build/lib/vfs/UnixGlob.java
   */
  private sealed interface ExcludePattern {
    fun matches(relativePath: String, patternCache: ConcurrentHashMap<String, Pattern>): Boolean

    /** A pattern without a wildcard excludes the equal path. */
    class ExactPath(private val path: String) : ExcludePattern {
      override fun matches(relativePath: String, patternCache: ConcurrentHashMap<String, Pattern>): Boolean = relativePath == path
    }

    /**
     * A head-tail pattern excludes each path that starts with the head and ends with the tail.
     * Bazel compares only the strings, with no check of the segments.
     */
    class HeadTail(private val head: String, private val tail: String) : ExcludePattern {
      override fun matches(relativePath: String, patternCache: ConcurrentHashMap<String, Pattern>): Boolean =
        relativePath.startsWith(head) && relativePath.endsWith(tail)
    }

    /** Each other pattern excludes each path that it matches by segments. */
    class Segments(private val patternParts: List<String>) : ExcludePattern {
      override fun matches(relativePath: String, patternCache: ConcurrentHashMap<String, Pattern>): Boolean =
        patternMatches(patternParts, relativePath, MatchMode.EXACT, patternCache)
    }

    companion object {
      /**
       * Returns the form of the pattern, or `null` for a pattern that Bazel rejects.
       */
      fun of(pattern: String): ExcludePattern? {
        if (GlobPatternValidator.isWildcardFree(pattern)) return ExactPath(pattern)
        GlobPatternValidator.splitHeadTail(pattern)?.let { (head, tail) -> return HeadTail(head, tail) }
        return if (GlobPatternValidator.validatePath(pattern) == null) Segments(pattern.split('/')) else null
      }
    }
  }
}
