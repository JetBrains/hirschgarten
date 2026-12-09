package org.jetbrains.bazel.ignore

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.project.DefaultProjectFactory
import com.intellij.psi.PsiFileFactory
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.StarlarkFileType
import org.jetbrains.bazel.languages.starlark.globbing.StarlarkGlob
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.StarlarkListLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.allStringContents
import org.jetbrains.bazel.languages.starlark.psi.ext.arguments
import org.jetbrains.bazel.languages.starlark.psi.ext.calledFunctionName
import org.jetbrains.bazel.languages.starlark.psi.ext.topLevelCalls
import org.jetbrains.bazel.utils.isUnder
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern
import kotlin.io.path.invariantSeparatorsPathString

@ApiStatus.Internal
interface BazelIgnoreMatcher {
  /**
   * Checks if given path matches the ignore criteria
   *
   * @param relativePath Path **relative** to repository root
   */
  fun match(relativePath: Path): Boolean

  companion object {
    val EMPTY = object : BazelIgnoreMatcher {
      override fun match(relativePath: Path): Boolean = false
    }
  }
}

@ApiStatus.Internal
object BazelIgnoreMatcherFactory {
  /**
   * https://bazel.build/run/bazelrc#bazel-behavior-files
   *
   * You can specify directories within the workspace that you want Bazel to ignore,
   * such as related projects that use other build systems.
   * Place a file called .bazelignore at the root of the workspace and add the directories
   * you want Bazel to ignore, one per line. Entries are relative to the workspace root.
   */
  fun fromBazelIgnoreFile(contents: String): BazelIgnoreMatcher {
    val entries =
      contents.lines()
        .filter { it.isNotBlank() }
        .filter { !it.startsWith("#") }
        .map { Path.of(it) }
        .toSet()

    if (entries.isEmpty())
      return BazelIgnoreMatcher.EMPTY

    return object : BazelIgnoreMatcher {
      override fun match(relativePath: Path): Boolean {
        return relativePath.isUnder(entries)
      }
    }
  }

  /**
   * https://bazel.build/rules/lib/globals/repo
   *
   * `ignore_directories`: this function takes a list of strings and a directory is ignored
   * if any of the given strings matches its repository-relative path according
   * to the semantics of the glob() function.
   * A pattern also ignores each descendant of a directory that it matches.
   *
   * Bazel: `IgnoredSubdirectories.matchingEntry`,
   * https://github.com/bazelbuild/bazel/blob/9.1.0/src/main/java/com/google/devtools/build/lib/cmdline/IgnoredSubdirectories.java
   */
  fun fromRepoBazelFile(contents: String): BazelIgnoreMatcher {

    val patterns: List<List<String>> = ReadAction.nonBlocking<List<List<String>>> {
      val fileElement = PsiFileFactory.getInstance(DefaultProjectFactory.getInstance().defaultProject).createFileFromText(
        "REPO.bazel",
        StarlarkFileType,
        contents,
      ) as StarlarkFile

      val ignoreDirectoriesCall =
        fileElement.topLevelCalls.firstOrNull { it.calledFunctionName == "ignore_directories" }
        ?: return@nonBlocking emptyList()

      val ignoreList: StarlarkListLiteralExpression =
        ignoreDirectoriesCall.arguments.singleOrNull()?.expression as? StarlarkListLiteralExpression
        ?: return@nonBlocking emptyList()

      ignoreList
        .allStringContents
        .map { it.split('/') }
    }.executeSynchronously()

    if (patterns.isEmpty())
      return BazelIgnoreMatcher.EMPTY

    return object : BazelIgnoreMatcher {
      private val cache: ConcurrentHashMap<String, Pattern> = StarlarkGlob.createCache()
      override fun match(relativePath: Path): Boolean {
        val pathString = relativePath.invariantSeparatorsPathString
        return patterns.any { pattern ->
          StarlarkGlob.patternMatches(pattern, pathString, StarlarkGlob.MatchMode.PREFIX, cache)
        }
      }
    }
  }
}
