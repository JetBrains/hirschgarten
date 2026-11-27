package org.jetbrains.bazel.nonmodule.sync.ideStarter

import com.intellij.openapi.ui.playback.PlaybackContext
import com.intellij.openapi.ui.playback.commands.PlaybackCommandCoroutineAdapter
import org.jetbrains.bazel.commons.RuleType
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.label.ResolvedLabel
import org.jetbrains.bazel.target.getTargetInfo
import org.jetbrains.bazel.target.targetStorage

internal class CheckNonModuleTargetsCommand(text: String, line: Int) : PlaybackCommandCoroutineAdapter(text, line) {
  override suspend fun doExecute(context: PlaybackContext) {
    val project = context.project
    val targetUtils = project.targetStorage
    val loadedTargets = targetUtils.allTargets().filterNot { (it as? ResolvedLabel)?.repoName == "bazel_tools" }
    val expectedTargets = setOf(
      Label.parse("//:bin"),
      Label.parse("//:test"),
      Label.parse("//:lib"),
      Label.parse("//first_level_dep:lib"),
      Label.parse("@//second_level_dep:lib")
    )
    check(loadedTargets.toSet() == expectedTargets) {
      "Expected targets: ${expectedTargets}, actual: ${loadedTargets.toSet()}"
    }

    val binInfo = checkNotNull(targetUtils.getTargetInfo(Label.parse("//:bin"))) { "No info for //:bin" }
    check(binInfo.kind.ruleType == RuleType.BINARY) {
      "Expected //:bin to be runnable, actual: ${binInfo.kind.ruleType}"
    }

    val testInfo = checkNotNull(targetUtils.getTargetInfo(Label.parse("//:test"))) { "No info for //:test" }
    check(testInfo.kind.ruleType == RuleType.TEST) {
      "Expected //:test to be testable, actual: ${testInfo.kind.ruleType}"
    }
  }

  companion object {
    const val PREFIX = "${CMD_PREFIX}checkNonModuleTargets"
  }
}
