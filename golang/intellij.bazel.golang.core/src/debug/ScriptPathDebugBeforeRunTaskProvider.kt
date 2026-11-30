package org.jetbrains.bazel.golang.debug

import com.intellij.execution.BeforeRunTask
import com.intellij.execution.BeforeRunTaskProvider
import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.util.Key
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.jetbrains.bazel.commons.RuleType
import org.jetbrains.bazel.golang.targetKinds.includesGo
import org.jetbrains.bazel.run.commandLine.parseAsProgramArguments
import org.jetbrains.bazel.run.config.BazelRunConfiguration
import org.jetbrains.bazel.run.debugInfo.DebugBuildResult
import org.jetbrains.bazel.run.debugInfo.DebugPreparationContext
import org.jetbrains.bazel.run.debugInfo.buildAndCheckDebugInfo
import org.jetbrains.bazel.run.debugInfo.buildExecutable
import org.jetbrains.bazel.run.debugInfo.checkDebugInfo
import org.jetbrains.bazel.run.debugInfo.withDebugPreparation
import org.jetbrains.bazel.run.state.HasBazelParams
import org.jetbrains.bazel.target.getTargetInfo
import org.jetbrains.bazel.target.targetStorage

private const val PROVIDER_NAME = "ScriptPathDebugBeforeRunTaskProvider"

private val PROVIDER_ID = Key.create<ScriptPathDebugBeforeRunTaskProvider.Task>(PROVIDER_NAME)

internal class ScriptPathDebugBeforeRunTaskProvider : BeforeRunTaskProvider<ScriptPathDebugBeforeRunTaskProvider.Task>() {
  class Task : BeforeRunTask<Task>(PROVIDER_ID)

  override fun createTask(runConfiguration: RunConfiguration): Task? {
    if (runConfiguration !is BazelRunConfiguration) return null
    return Task()
  }

  override fun getId(): Key<Task> = PROVIDER_ID

  override fun getName() = PROVIDER_NAME

  override fun executeTask(
    context: DataContext,
    configuration: RunConfiguration,
    environment: ExecutionEnvironment,
    task: Task,
  ): Boolean {
    val runConfiguration = BazelRunConfiguration.get(environment)
    // EXECUTABLE_KEY is not present for non-debugging run config
    val executableKey = environment.getCopyableUserData(EXECUTABLE_KEY) ?: return true
    val project = environment.project
    val targetUtils = project.targetStorage
    val targetInfos = runConfiguration.targets.mapNotNull { targetUtils.getTargetInfo(it) }
    if (targetInfos.any { !it.kind.includesGo() || (it.kind.ruleType != RuleType.TEST && it.kind.ruleType != RuleType.BINARY) }) {
      return false
    }
    val target = runConfiguration.targets.single()
    val additionalBazelParams = parseAsProgramArguments((runConfiguration.handler?.state as? HasBazelParams)?.additionalBazelParams)

    // runBlocking instead of runBlockingCancellable because before run tasks aren't cancellable
    val buildResult = try {
      runBlocking {
        withDebugPreparation(project, target, runConfiguration.name) { buildGoExecutable(additionalBazelParams) }
      }
    }
    // the console shows the failure
    catch (_: ExecutionException) {
      return false
    }
    catch (_: CancellationException) {
      return false
    }

    executableKey.set(buildResult.executable)
    return true
  }
}

@Throws(ExecutionException::class)
context(_: DebugPreparationContext)
private suspend fun buildGoExecutable(additionalBazelParams: List<String>): DebugBuildResult {
  return buildAndCheckDebugInfo(
    build = { rebuild -> buildExecutable(rebuild, additionalBazelParams) },
    checkDebugInfo = { build -> checkDebugInfo(build.targets, GoDebugInfoCheck::check) },
  )
}
