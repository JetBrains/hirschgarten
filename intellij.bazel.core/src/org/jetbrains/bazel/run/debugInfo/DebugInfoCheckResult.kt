package org.jetbrains.bazel.run.debugInfo

import com.google.devtools.intellij.ideinfo.IntellijIdeInfo.ActionInfo
import com.google.devtools.intellij.ideinfo.IntellijIdeInfo.CompilationMode
import com.intellij.openapi.util.NlsSafe
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.label.Label

@ApiStatus.Internal
data class DebugInfoIssue(val label: Label, val action: ActionInfo, val compilationMode: CompilationMode) {

  override fun toString(): @NlsSafe String {
    return "$label (${action.mnemonic}, ${compilationMode.name.lowercase()}): ${action.argumentsList.joinToString(" ")}"
  }
}

@ApiStatus.Internal
data class DebugInfoCheckResult(val issues: List<DebugInfoIssue>) {

  /** Returns true if `--compilation_mode=dbg` might add the missing debug info. */
  val isFixableByCompilationMode: Boolean get() = issues.all { it.compilationMode != CompilationMode.DBG }

  val targetsWithoutDebugInfoCount: Int get() = issues.map { it.label }.distinct().size

  // a transition can set the compilation mode of a target, thus one build can mix the modes
  val targetsWithoutDbgCount: Int
    get() = issues
      .filter { it.compilationMode == CompilationMode.FASTBUILD || it.compilationMode == CompilationMode.OPT }
      .map { it.label }
      .distinct()
      .size
}
