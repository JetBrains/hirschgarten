package org.jetbrains.bazel.languages.starlark.globbing

import com.intellij.openapi.components.service
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.parentOfType
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.bazelversion.psi.toSemVer
import org.jetbrains.bazel.languages.bazelversion.service.BazelVersionCheckerService
import org.jetbrains.bazel.languages.starlark.psi.StarlarkPositionalArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFalseLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkListLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkKeywordArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStarArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTrueLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.decodedText
import org.jetbrains.bazel.languages.starlark.psi.ext.allStringLiterals
import org.jetbrains.bazel.languages.starlark.psi.ext.arguments
import org.jetbrains.bazel.languages.starlark.psi.ext.calledFunctionName
import org.jetbrains.bazel.languages.starlark.psi.ext.keywordArgument
import org.jetbrains.bazel.languages.starlark.references.findBuildFile

@ApiStatus.Internal
fun StarlarkCallExpression.asGlobCallOrNull(): StarlarkGlobCall? = when {
    calledFunctionName == "glob" -> StarlarkGlobCall(this)
    else -> null
}

/**
 * Returns the glob call whose include list or exclude list holds this literal as a pattern.
 */
@ApiStatus.Internal
fun StarlarkStringLiteralExpression.patternGlobCallOrNull(): StarlarkGlobCall? {
  val glob = parentOfType<StarlarkCallExpression>()?.asGlobCallOrNull() ?: return null
  return glob.takeIf { this in it.includeLiterals() || it.isExcludeLiteral(this) }
}

@ApiStatus.Internal
@JvmInline
value class StarlarkGlobCall internal constructor(val call: StarlarkCallExpression) {

  val calledExpression: StarlarkReferenceExpression
    get() = call.callee as StarlarkReferenceExpression

  val allowEmptyArgument: StarlarkKeywordArgumentExpression?
    get() = call.keywordArgument(ALLOW_EMPTY)

  fun isEmptyAllowed(): Boolean = when (allowEmptyArgument?.expression) {
    is StarlarkTrueLiteralExpression -> true
    is StarlarkFalseLiteralExpression -> false
    else -> call.project.service<BazelVersionCheckerService>().currentBazelVersion?.toSemVer()?.major?.let { it < 8 } ?: false
  }

  fun matcher(): StarlarkGlob? = CachedValuesManager.getCachedValue(call) {
    CachedValueProvider.Result.create(buildMatcher(), PsiModificationTracker.MODIFICATION_COUNT)
  }

  /**
   * Returns `true` if the matcher knows each include pattern.
   * The include list must be a list literal of string literals, or the call must have no include argument.
   * A reference, another expression, or a `*args` or `**kwargs` argument hides the patterns.
   */
  fun areIncludePatternsKnown(): Boolean {
    if (call.arguments.any { it is StarlarkStarArgumentExpression }) return false
    val include = includeArgument() ?: return true
    val list = include.expression as? StarlarkListLiteralExpression ?: return false
    return list.elements.all { it is StarlarkStringLiteralExpression }
  }

  /**
   * Returns the string literals of the include list.
   */
  fun includeLiterals(): List<StarlarkStringLiteralExpression> = includes()?.allStringLiterals.orEmpty()

  /**
   * Returns the string literals of the exclude list.
   */
  fun excludeLiterals(): List<StarlarkStringLiteralExpression> = excludes()?.allStringLiterals.orEmpty()

  /**
   * Returns `true` if the include [pattern] alone matches a file of the package.
   * The glob does not go into a subpackage, and it uses the 'exclude_directories' argument of the call.
   */
  fun patternMatchesAnyFile(pattern: String): Boolean =
    buildMatcher(listOf(pattern), emptyList())?.execute()?.isNotEmpty() ?: true

  /**
   * Returns `true` if [literal] is a pattern of the exclude list.
   */
  fun isExcludeLiteral(literal: StarlarkStringLiteralExpression): Boolean = literal in excludeLiterals()

  /**
   * Returns the files that the include [pattern] matches and that the exclude patterns of the call keep.
   */
  fun includePatternFiles(pattern: String): List<VirtualFile> =
    buildMatcher(listOf(pattern), excludeLiterals().mapNotNull { it.decodedText })?.execute().orEmpty()

  /**
   * Returns the file that the wildcard-free [path] names, with the exclude patterns of the call ignored.
   * The path does not go into a subpackage, and it uses the 'exclude_directories' argument of the call.
   */
  fun exactPathFile(path: String): VirtualFile? = buildMatcher(listOf(path), emptyList())?.execute()?.singleOrNull()

  /**
   * Returns the files of the package that the exclude [pattern] matches, with the include patterns of the call ignored.
   */
  fun excludePatternFiles(pattern: String): List<VirtualFile> {
    val all = buildMatcher(listOf(ALL_FILES), emptyList())?.execute() ?: return emptyList()
    val kept = buildMatcher(listOf(ALL_FILES), listOf(pattern))?.execute()?.toSet() ?: return emptyList()
    return all.filterNot { it in kept }
  }

  private fun buildMatcher(): StarlarkGlob? =
    buildMatcher(includeLiterals().mapNotNull { it.decodedText }, excludeLiterals().mapNotNull { it.decodedText })

  private fun buildMatcher(includes: List<String>, excludes: List<String>): StarlarkGlob? {
    val containingDirectory = call.containingFile?.parent?.virtualFile ?: return null

    fun directoryFilter(base: String): (VirtualFile) -> Boolean = { dir ->
      dir.path == base || findBuildFile(dir) == null
    }

    return StarlarkGlob
      .forPath(containingDirectory)
      .addPatterns(includes)
      .addExcludes(excludes)
      .setExcludeDirectories(areDirectoriesExcluded())
      .setDirectoryFilter(directoryFilter(containingDirectory.path))
      .build()
  }

  private fun includeArgument() = call.keywordArgument(INCLUDE) ?: call.arguments.firstOrNull() as? StarlarkPositionalArgumentExpression

  private fun includes(): StarlarkListLiteralExpression? = includeArgument()?.expression as? StarlarkListLiteralExpression

  private fun excludes(): StarlarkListLiteralExpression? {
    val exclude = call.keywordArgument(EXCLUDE) ?: call.arguments.getOrNull(1) as? StarlarkPositionalArgumentExpression
    return exclude?.expression as? StarlarkListLiteralExpression
  }

  private fun areDirectoriesExcluded(): Boolean {
    // '0' and '1' are the only accepted values
    val value = call.keywordArgument(EXCLUDE_DIRECTORIES)?.expression ?: return true
    return value.text != "0"
  }

  private companion object {
    const val INCLUDE = "include"
    const val EXCLUDE = "exclude"
    const val EXCLUDE_DIRECTORIES = "exclude_directories"
    const val ALLOW_EMPTY = "allow_empty"
    const val ALL_FILES = "**"
  }
}
