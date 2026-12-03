package org.jetbrains.bazel.clion.run

import com.intellij.openapi.project.Project
import com.intellij.task.ProjectModelBuildTask
import com.intellij.task.ProjectTask
import com.intellij.task.ProjectTaskContext
import com.intellij.task.ProjectTaskRunner
import com.jetbrains.cidr.execution.CidrBuildConfiguration
import com.jetbrains.cidr.execution.CidrRunConfigurationUtil
import com.jetbrains.cidr.execution.build.CidrBuildConfigurationProvider
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.buildTask.toTaskRunnerResult
import org.jetbrains.bazel.commons.BazelStatus
import org.jetbrains.bazel.commons.constants.Constants
import org.jetbrains.bazel.coroutines.BazelCoroutineService
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.languages.bazelrc.flags.Flag
import org.jetbrains.bazel.progress.TaskConsole
import org.jetbrains.bazel.run.commandLine.parseAsProgramArguments
import org.jetbrains.bazel.run.config.BazelRunConfiguration
import org.jetbrains.bazel.run.state.GenericRunConfigurationState
import org.jetbrains.bazel.server.BazelServerFacade
import org.jetbrains.bazel.server.tasks.BuildTargetTask
import org.jetbrains.bazel.server.tasks.runBuildTargetTask
import org.jetbrains.bsp.protocol.CompileParams
import org.jetbrains.bsp.protocol.TaskId
import org.jetbrains.concurrency.Promise
import org.jetbrains.concurrency.toPromiseWithoutLogError

/**
 * Allows building the targets from the currently selected run configuration in CLion
 */
internal class BazelBuildConfigurationProvider : CidrBuildConfigurationProvider {
  override fun getBuildableConfigurations(project: Project): List<CidrBuildConfiguration> {
    val configuration = CidrRunConfigurationUtil.getSelectedRunConfiguration(project, BazelRunConfiguration::class.java) ?: return emptyList()
    val targets = configuration.targets.takeIf { it.isNotEmpty() } ?: return emptyList()
    val bazelFlags = parseAsProgramArguments((configuration.handler?.state as? GenericRunConfigurationState)?.additionalBazelParams)
    return listOf(BazelCcBuildConfiguration(targets, removeRunAndTestFlags(bazelFlags)))
  }

  override fun getCleanableConfigurations(project: Project): List<CidrBuildConfiguration> = emptyList()
}

private class BazelCcBuildConfiguration(val targets: List<Label>, val bazelFlags: List<String>) : CidrBuildConfiguration {
  override fun getName(): String = Constants.BAZEL_DISPLAY_NAME
}

@ApiStatus.Internal
class CcRunConfigProjectTaskRunner : ProjectTaskRunner() {
  override fun canRun(project: Project, projectTask: ProjectTask, context: ProjectTaskContext?): Boolean =
    (projectTask as? ProjectModelBuildTask<*>)?.buildableElement is BazelCcBuildConfiguration

  override fun run(project: Project, context: ProjectTaskContext, vararg tasks: ProjectTask?): Promise<Result> = BazelCoroutineService.getInstance(project).startAsync {
    // Since there's only one selected run configuration, there can't be more than one task, and an empty list isn't passed.
    val buildConfiguration = (tasks.first() as ProjectModelBuildTask<*>).buildableElement as BazelCcBuildConfiguration
    val buildTargetTask = object : BuildTargetTask {
      override suspend fun build(
        server: BazelServerFacade,
        targetIds: List<Label>,
        buildConsole: TaskConsole,
        taskId: TaskId,
        debugFlags: List<String>,
      ): BazelStatus {
        val compileParams =
          CompileParams(
            targets = targetIds,
            taskId = taskId,
            /**
             * Technically, there can alsoj be run-specific flags in `.bazelrc`, but we can't use `bazel run` without running
             * (--script_path supports only one target), and parsing `.bazelrc` is too much effort for this edge case.
             */
            arguments = debugFlags + buildConfiguration.bazelFlags,
          )
        return server.buildTargetCompile(compileParams).statusCode
      }
    }

    runBuildTargetTask(
      buildConfiguration.targets,
      project,
      isDebug = false,
      buildTargetTask,
    ).toTaskRunnerResult()
  }.toPromiseWithoutLogError()
}


/**
 * Removes the flags that `bazel run`, `bazel test` and `bazel coverage` accept, but `bazel build` rejects.
 */
@ApiStatus.Internal
fun removeRunAndTestFlags(flags: List<String>): List<String> {
  val result = mutableListOf<String>()
  var i = 0
  while (i < flags.size) {
    val flag = flags[i++]
    val knownFlag = if (flag.startsWith("--")) Flag.byName(flag.substringBefore('=')) else null
    if (knownFlag == null) {
      result.add(flag)
      continue
    }
    val shouldBeRemoved = "build" !in knownFlag.option.commands
    val valueArgument = if ('=' !in flag && knownFlag.takesValue()) flags.getOrNull(i++) else null
    if (!shouldBeRemoved) {
      result.addAll(listOfNotNull(flag, valueArgument))
    }
  }
  return result
}

private fun Flag.takesValue(): Boolean =
  when (this) {
    is Flag.Boolean, is Flag.TriState, is Flag.Void -> false
    is Flag.Unknown, is Flag.Integer, is Flag.Path, is Flag.Double, is Flag.Duration, is Flag.Str, is Flag.Label, is Flag.OneOf -> true
  }
