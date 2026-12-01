package org.jetbrains.bazel.run.debugInfo

import com.google.devtools.intellij.ideinfo.IntellijIdeInfo.TargetIdeInfo
import com.intellij.aspect.lib.INTELLIJ_DEBUG_ASPECT
import com.intellij.aspect.lib.OutputGroups
import com.intellij.aspect.lib.readTargetFromFile
import com.intellij.build.events.MessageEvent
import com.intellij.build.events.impl.FailureResultImpl
import com.intellij.execution.CantRunException
import com.intellij.execution.ExecutionException
import com.intellij.execution.RunCanceledByUserException
import com.intellij.openapi.diagnostic.ControlFlowException
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.NlsContexts
import com.intellij.openapi.util.NlsSafe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.action.saveAllFiles
import org.jetbrains.bazel.bazelrunner.params.BazelFlag
import org.jetbrains.bazel.commons.BazelStatus
import org.jetbrains.bazel.commons.constants.Constants
import org.jetbrains.bazel.config.BazelPluginBundle
import org.jetbrains.bazel.config.rootDir
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.languages.projectview.debugFlags
import org.jetbrains.bazel.languages.projectview.setDbgCompilationMode
import org.jetbrains.bazel.progress.ConsoleService
import org.jetbrains.bazel.progress.TaskConsole
import org.jetbrains.bazel.progress.withSubtask
import org.jetbrains.bazel.run.task.BazelBuildTaskListener
import org.jetbrains.bazel.server.bsp.managers.resolveAspectLabel
import org.jetbrains.bazel.server.connection
import org.jetbrains.bazel.server.tasks.BazelBuildSound
import org.jetbrains.bazel.server.tasks.ScriptPathBuildTargetTask
import org.jetbrains.bazel.taskEvents.BazelTaskEventsService
import org.jetbrains.bazel.utils.ExecutableInfo
import org.jetbrains.bazel.utils.UnexpectedScriptContentException
import org.jetbrains.bsp.protocol.RunParams
import org.jetbrains.bsp.protocol.TaskGroupId
import org.jetbrains.bsp.protocol.TaskId
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.random.Random

@ApiStatus.Internal
class DebugBuildFailedException : CantRunException.CustomProcessedCantRunException(), ControlFlowException

@ApiStatus.Internal
class DebugBuildResult(
  val executable: ExecutableInfo,

  /** All targets that Bazel built for the executable, empty if the debug aspect did not run. */
  val targets: List<TargetIdeInfo>,
)

@ApiStatus.Internal
interface DebugPreparationContext {
  val project: Project
  val label: Label
  val taskId: TaskId

  fun reportWarning(message: @NlsSafe String, description: @NlsSafe String? = null)
  suspend fun <T> subtask(title: @NlsContexts.ProgressTitle String, body: suspend context(DebugPreparationContext) () -> T): T
}

private class DebugPreparationContextImpl(
  override val project: Project,
  override val label: Label,
  private val console: TaskConsole,
  override val taskId: TaskId,
) : DebugPreparationContext {

  override fun reportWarning(message: @NlsSafe String, description: @NlsSafe String?) {
    console.addDiagnosticMessage(taskId, message = message, description = description, severity = MessageEvent.Kind.WARNING)
  }

  override suspend fun <T> subtask(title: @NlsContexts.ProgressTitle String, body: suspend context(DebugPreparationContext) () -> T): T {
    // the retry runs the same subtasks again, thus each run needs its own id
    return console.withSubtask(taskId.uniqueSubTask("debug"), title) { subtaskId ->
      body(DebugPreparationContextImpl(project, label, console, subtaskId))
    }
  }
}

@ApiStatus.Internal
context(ctx: DebugPreparationContext)
suspend fun <T> debugSubtask(title: @NlsContexts.ProgressTitle String, body: suspend context(DebugPreparationContext) () -> T): T {
  return ctx.subtask(title, body)
}

/**
 * Builds the target and writes the run script with one `bazel run --script_path`. The same command
 * also runs the `intellij_debug_aspect`, if the last sync deployed it.
 * The rebuild is the build after the user chose `--compilation_mode=dbg`. It first writes the flag to the project view file.
 */
@Throws(ExecutionException::class)
@ApiStatus.Internal
context(ctx: DebugPreparationContext)
suspend fun buildExecutable(
  rebuild: Boolean,
  additionalBazelParams: List<String>,
  arguments: List<String> = emptyList(),
  environment: Map<String, String> = emptyMap(),
): DebugBuildResult {
  val title = BazelPluginBundle.message(if (rebuild) "debug.task.rebuild" else "debug.task.discover.execution.environment")
  return debugSubtask(title) {
    if (rebuild) setDbgCompilationMode(ctx.project)
    buildScript(additionalBazelParams, arguments, environment)
  }
}

/** Reports the issues as one warning. Returns null if the debug aspect did not run. */
@ApiStatus.Internal
context(ctx: DebugPreparationContext)
suspend fun checkDebugInfo(targets: List<TargetIdeInfo>, check: (List<TargetIdeInfo>) -> DebugInfoCheckResult): DebugInfoCheckResult? {
  if (targets.isEmpty()) return null

  return debugSubtask(BazelPluginBundle.message("debug.task.check.debug.info")) {
    check(targets).also { result ->
      if (result.issues.isNotEmpty()) {
        ctx.reportWarning(
          BazelPluginBundle.message("debug.warning.no.debug.info", result.targetsWithoutDebugInfoCount),
          result.issues.joinToString("\n"),
        )
      }
    }
  }
}

/**
 * Asks the user how to continue if [checkDebugInfo] finds issues in the result of [build].
 * If the user chooses `--compilation_mode=dbg`, builds again with `rebuild = true`.
 */
@Throws(ExecutionException::class)
@ApiStatus.Internal
context(ctx: DebugPreparationContext)
suspend fun <Result> buildAndCheckDebugInfo(
  build: suspend (rebuild: Boolean) -> Result,
  checkDebugInfo: suspend (Result) -> DebugInfoCheckResult?,
): Result {
  val result = build(false)
  if (resolveDebugInfoIssues(ctx.project, ctx.label, checkDebugInfo(result), allowRetry = true) != DebugInfoDecision.RETRY_WITH_DBG) {
    return result
  }

  val rebuildResult = build(true)
  resolveDebugInfoIssues(ctx.project, ctx.label, checkDebugInfo(rebuildResult), allowRetry = false)
  return rebuildResult
}

context(ctx: DebugPreparationContext)
private suspend fun buildScript(
  additionalBazelParams: List<String>,
  arguments: List<String>,
  environment: Map<String, String>,
): DebugBuildResult {
  val scriptPath = try {
    withContext(Dispatchers.IO) {
      ScriptPathBuildTargetTask.createTempScriptFile()
    }
  }
  catch (e: IOException) {
    throw ExecutionException(BazelPluginBundle.message("debug.error.script.create.failed"), e)
  }

  try {
    val aspectParams = debugAspectParams()

    val (status, infoFiles) = ctx.project.connection.runWithServer(ctx.taskId) { server ->
      val bazelParams = buildList {
        addAll(ScriptPathBuildTargetTask.scriptPathParams(scriptPath))
        addAll(aspectParams)
        addAll(server.projectView.debugFlags)
        addAll(additionalBazelParams)
      }

      val params = RunParams(
        taskId = ctx.taskId,
        target = ctx.label,
        additionalBazelParams = bazelParams,
        checkVisibility = true,
        environmentVariables = environment,
        arguments = arguments,
      )

      saveAllFiles()
      val result = BazelBuildSound().playForRun { server.buildTargetRun(params) }
      result.buildStatus to result.infoFiles
    }

    if (status != BazelStatus.SUCCESS) {
      throw DebugBuildFailedException()
    }

    val executableInfo = withContext(Dispatchers.IO) {
      ExecutableInfo.fromBazelRunScript(Files.readString(scriptPath)).also { it.createRequiredDirectories() }
    }

    return DebugBuildResult(executableInfo, readDebugTargets(infoFiles))
  }
  catch (e: IOException) {
    throw ExecutionException(BazelPluginBundle.message("debug.error.script.read.failed"), e)
  }
  catch (e: UnexpectedScriptContentException) {
    throw ExecutionException(BazelPluginBundle.message("debug.error.script.parse.failed"), e)
  }
  finally {
    withContext(NonCancellable + Dispatchers.IO) {
      runCatching { Files.deleteIfExists(scriptPath) }
    }
  }
}

/** Returns no flags and reports a warning if the last sync did not deploy the debug aspect. */
context(ctx: DebugPreparationContext)
private suspend fun debugAspectParams(): List<String> {
  if (!isDebugAspectDeployed()) {
    ctx.reportWarning(BazelPluginBundle.message("debug.warning.aspect.not.deployed"))
    return emptyList()
  }

  return listOf(
    BazelFlag.aspect(resolveAspectLabel(INTELLIJ_DEBUG_ASPECT.location.toString())),
    BazelFlag.outputGroups(listOf("+${OutputGroups.INFO.groupName}", "+${OutputGroups.DEBUG.groupName}")),
  )
}

/**
 * Only a sync deploys the aspects, thus the files of an older plugin version can miss the debug aspect.
 *
 * TODO: this is a very simple heuristic, maybe could re-deploy the aspect here or check some sha-sum instead?
 */
context(ctx: DebugPreparationContext)
private suspend fun isDebugAspectDeployed(): Boolean {
  val path = ctx.project.rootDir.toNioPath()
    .resolve(Constants.DOT_BAZELBSP_DIR_NAME)
    .resolve(INTELLIJ_DEBUG_ASPECT.location.file)

  return withContext(Dispatchers.IO) { Files.exists(path) }
}

/** Reports all files that it cannot read as one warning. */
context(ctx: DebugPreparationContext)
private suspend fun readDebugTargets(infoFiles: Set<Path>): List<TargetIdeInfo> {
  val problems = mutableListOf<String>()
  val targets = withContext(Dispatchers.IO) {
    infoFiles.mapNotNull { path ->
      readTargetFromFile(path) { msg -> problems += "$path: ${msg.orEmpty()}" }
    }
  }

  if (problems.isNotEmpty()) {
    ctx.reportWarning(BazelPluginBundle.message("debug.warning.info.read.failed", problems.size), problems.joinToString("\n"))
  }

  return targets
}

/**
 * Runs [body] in a console task. The cancel button of the console cancels [body].
 * Throws the exception of [body] after it marks the task as failed or canceled.
 */
@ApiStatus.Internal
suspend fun <T> withDebugPreparation(
  project: Project,
  label: Label,
  runName: @NlsSafe String,
  body: suspend context(DebugPreparationContext) () -> T,
): T {
  val console = ConsoleService.getInstance(project).buildConsole
  val taskGroupId = TaskGroupId("debug-${Random.nextBytes(8).toHexString()}")
  val taskId = taskGroupId.task("debug")

  val taskEvents = BazelTaskEventsService.getInstance(project)
  taskEvents.saveListener(taskGroupId, BazelBuildTaskListener(console))

  val job = currentCoroutineContext().job
  console.startTask(
    taskId = taskId,
    title = BazelPluginBundle.message("debug.task.title"),
    message = BazelPluginBundle.message("debug.task.message", runName),
    cancelAction = { job.cancel() },
  )

  try {
    val result = body(DebugPreparationContextImpl(project, label, console, taskId))
    console.finishTask(taskId, BazelPluginBundle.message("debug.task.status.done"))
    return result
  }
  catch (e: Throwable) {
    when (e) {
      // the user can cancel in the console or in the debug info dialog.
      is CancellationException, is RunCanceledByUserException -> {
        console.finishTask(taskId, BazelPluginBundle.message("debug.task.status.canceled"))
      }
      is DebugBuildFailedException -> {
        // The diagnostics are in the console, don't show the exception to the user
        console.finishTask(taskId, BazelPluginBundle.message("debug.task.status.failed"), FailureResultImpl())
      }
      else -> {
        console.finishTask(taskId, BazelPluginBundle.message("debug.task.status.failed"), FailureResultImpl(e))
      }
    }
    throw e
  }
  finally {
    taskEvents.removeListener(taskGroupId)
  }
}
