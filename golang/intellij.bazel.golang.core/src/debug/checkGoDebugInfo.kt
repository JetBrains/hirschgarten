package org.jetbrains.bazel.golang.debug

import com.google.devtools.intellij.ideinfo.IntellijIdeInfo.ActionInfo
import com.google.devtools.intellij.ideinfo.IntellijIdeInfo.TargetIdeInfo
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.annotations.VisibleForTesting
import org.jetbrains.bazel.label.label
import org.jetbrains.bazel.run.debugInfo.DebugInfoCheckResult
import org.jetbrains.bazel.run.debugInfo.DebugInfoIssue

@ApiStatus.Internal
object GoDebugInfoCheck {
  fun check(targets: Collection<TargetIdeInfo>): DebugInfoCheckResult {
    val issues = targets.filter { it.hasGoDebugInfo() }.flatMap { target ->
      val info = target.goDebugInfo
      val mode = info.compilationMode

      val compileIssues = info.compileActionsList
        .filter { !it.hasGoCompileDebugInfo() }
        .map { DebugInfoIssue(target.label(), it, mode) }

      val linkIssues = info.linkActionsList
        .filter { !it.hasGoLinkDebugInfo() }
        .map { DebugInfoIssue(target.label(), it, mode) }

      compileIssues + linkIssues
    }

    return DebugInfoCheckResult(issues)
  }
}

/**
 * rules_go adds `-N -l` for `--compilation_mode=dbg`, see [the debug setting](https://github.com/bazel-contrib/rules_go/blob/master/go/modes.rst#build-settings).
 * The flags disable the optimizations and the inlining, see [cmd/compile](https://pkg.go.dev/cmd/compile).
 */
@VisibleForTesting
@ApiStatus.Internal
fun ActionInfo.hasGoCompileDebugInfo(): Boolean {
  val flags = goCompileFlags()
  return lastBoolFlag(flags, "N") == true && lastBoolFlag(flags, "l") == true && lastBoolFlag(flags, "dwarf") != false
}

/**
 * `-w` and `-s` drop the debug info, see [cmd/link](https://pkg.go.dev/cmd/link).
 */
@VisibleForTesting
@ApiStatus.Internal
fun ActionInfo.hasGoLinkDebugInfo(): Boolean {
  val dropsDebugInfo = lastBoolFlag(argumentsList, "w") ?: (lastBoolFlag(argumentsList, "s") == true)
  return !dropsDebugInfo
}

private fun ActionInfo.goCompileFlags(): List<String> {
  val index = argumentsList.indexOf("-gcflags")
  if (index < 0 || index + 1 >= argumentsCount) return emptyList()
  return argumentsList[index + 1].split(' ').filter { it.isNotEmpty() }
}

// https://pkg.go.dev/strconv#ParseBool
private val goFlagsTruthyValues = listOf("1", "t", "T", "TRUE", "true", "True")

private fun lastBoolFlag(arguments: List<String>, name: String): Boolean? {
  val last = arguments.lastOrNull { it == "-$name" || it.startsWith("-$name=") } ?: return null
  return last == "-$name" || last.substringAfter('=') in goFlagsTruthyValues
}
