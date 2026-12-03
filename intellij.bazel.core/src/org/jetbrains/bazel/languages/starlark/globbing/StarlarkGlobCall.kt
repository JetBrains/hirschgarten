package org.jetbrains.bazel.languages.starlark.globbing

import com.intellij.openapi.components.service
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.bazelversion.psi.toSemVer
import org.jetbrains.bazel.languages.bazelversion.service.BazelVersionCheckerService
import org.jetbrains.bazel.languages.starlark.psi.StarlarkPositionalArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFalseLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkListLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkKeywordArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTrueLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.allStringContents
import org.jetbrains.bazel.languages.starlark.psi.ext.arguments
import org.jetbrains.bazel.languages.starlark.psi.ext.calledFunctionName
import org.jetbrains.bazel.languages.starlark.psi.ext.keywordArgument
import org.jetbrains.bazel.languages.starlark.references.findBuildFile

@ApiStatus.Internal
fun StarlarkCallExpression.asGlobCallOrNull(): StarlarkGlobCall? = when {
    calledFunctionName == "glob" -> StarlarkGlobCall(this)
    else -> null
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

  private fun buildMatcher(): StarlarkGlob? {
    val containingDirectory = call.containingFile?.parent?.virtualFile ?: return null

    fun listContents(expr: PsiElement?): List<String> {
      if (expr !is StarlarkListLiteralExpression) {
        return emptyList()
      }
      return expr.allStringContents
    }

    fun directoryFilter(base: String): (VirtualFile) -> Boolean = { dir ->
      dir.path == base || findBuildFile(dir) == null
    }

    return StarlarkGlob
      .forPath(containingDirectory)
      .addPatterns(listContents(includes()))
      .addExcludes(listContents(excludes()))
      .setExcludeDirectories(areDirectoriesExcluded())
      .setDirectoryFilter(directoryFilter(containingDirectory.path))
      .build()
  }

  private fun includes(): PsiElement? {
    val include = call.keywordArgument(INCLUDE) ?: call.arguments.firstOrNull() as? StarlarkPositionalArgumentExpression
    return include?.expression
  }

  private fun excludes(): PsiElement? = call.keywordArgument(EXCLUDE)?.expression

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
  }
}
