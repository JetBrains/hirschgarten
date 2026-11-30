package org.jetbrains.bazel.clion.run.debug

import com.intellij.cidr.debugger.profiles.CidrDebugProfileManager
import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.RunProfile
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.configurations.RunnerSettings
import com.intellij.execution.executors.DefaultDebugExecutor
import com.intellij.execution.runners.AsyncProgramRunner
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.ui.RunContentDescriptor
import com.intellij.openapi.application.EDT
import com.intellij.util.asSafely
import com.jetbrains.cidr.cpp.execution.DebugProfileErrorWithCustomNotification
import com.jetbrains.cidr.cpp.execution.showMissingDebugProfileNotification
import com.jetbrains.cidr.execution.CidrRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.annotations.NonNls
import org.jetbrains.bazel.clion.BazelCLionCoreBundle
import org.jetbrains.bazel.clion.run.CcRunHandler
import org.jetbrains.bazel.clion.run.CcTestHandler
import org.jetbrains.bazel.clion.workspace.CcDebugSessionConfigurations
import org.jetbrains.bazel.coroutines.BazelCoroutineService
import org.jetbrains.bazel.run.commandLine.parseAsProgramArguments
import org.jetbrains.bazel.run.config.BazelRunConfiguration
import org.jetbrains.bazel.run.debugInfo.DebugPreparationContext
import org.jetbrains.bazel.run.debugInfo.buildAndCheckDebugInfo
import org.jetbrains.bazel.run.debugInfo.buildExecutable
import org.jetbrains.bazel.run.debugInfo.checkDebugInfo
import org.jetbrains.bazel.run.debugInfo.debugSubtask
import org.jetbrains.bazel.run.debugInfo.withDebugPreparation
import org.jetbrains.bazel.sync.status.isSyncInProgress
import org.jetbrains.bazel.sync.workspace.snapshot.toWorkspaceTargetKey
import org.jetbrains.concurrency.Promise
import org.jetbrains.concurrency.toPromiseWithoutLogError

class CcDebugRunner : AsyncProgramRunner<RunnerSettings>() {

  override fun getRunnerId(): @NonNls String = "CcDebugRunner"

  override fun canRun(executorId: String, profile: RunProfile): Boolean {
    return executorId == DefaultDebugExecutor.EXECUTOR_ID &&
           profile is BazelRunConfiguration &&
           profile.targets.size == 1 &&
           (profile.handler is CcRunHandler || profile.handler is CcTestHandler) &&
           // the debug session needs the workspace snapshot, which the sync replaces
           !profile.project.isSyncInProgress()
  }

  @Throws(ExecutionException::class)
  override fun execute(environment: ExecutionEnvironment, state: RunProfileState): Promise<RunContentDescriptor?> {
    val ccState = state.asSafely<CcDebugCommandLineState>()
                  ?: throw ExecutionException(BazelCLionCoreBundle.message("debug.error.invalid.state"))

    val label = BazelRunConfiguration.get(environment).targets.singleOrNull()
                ?: throw ExecutionException(BazelCLionCoreBundle.message("debug.error.no.single.target"))

    val debugProfile = CidrDebugProfileManager.getInstance().getCurrentDebugProfile(environment.project)
    if (debugProfile == null) {
      showMissingDebugProfileNotification(environment.project)
      throw DebugProfileErrorWithCustomNotification()
    }
    ccState.debugProfile = debugProfile

    val deferred = BazelCoroutineService.getInstance(environment.project).startAsync {
      withDebugPreparation(environment.project, label, environment.runProfile.name) {
        prepareDebugSession(ccState)

        withContext(Dispatchers.EDT) {
          CidrRunner.startDebugDescriptor(ccState, environment, false)
        }
      }
    }

    return deferred.toPromiseWithoutLogError()
  }
}

@Throws(ExecutionException::class)
context(ctx: DebugPreparationContext)
private suspend fun prepareDebugSession(state: CcDebugCommandLineState) {
  val (build, targetInfo) = buildAndCheckDebugInfo(
    build = { rebuild ->
      // the build comes first, because the debug aspect reports the configuration of the target
      val build = buildExecutable(
        rebuild = rebuild,
        additionalBazelParams = parseAsProgramArguments(state.bazelState.additionalBazelParams),
        arguments = parseAsProgramArguments(state.bazelState.programArguments),
        environment = state.bazelState.env.envs,
      )

      // the last sync did not use dbg, thus the snapshot usually does not contain the configuration of the new build
      val targetInfo = debugSubtask(BazelCLionCoreBundle.message("debug.task.discover.target")) {
        collectTargetInfo(build.targets, reportUnknownConfiguration = !rebuild)
      }

      build to targetInfo
    },
    checkDebugInfo = { (build, _) -> checkDebugInfo(build.targets) { checkCcDebugInfo(ctx.project, it) } },
  )

  val targets = listOf(targetInfo.target.key) + build.targets.map { it.key.toWorkspaceTargetKey() }
  CcDebugSessionConfigurations.getInstance(ctx.project).update(targets)

  state.targetInfo = targetInfo
  state.executionInfo = build.executable
}
