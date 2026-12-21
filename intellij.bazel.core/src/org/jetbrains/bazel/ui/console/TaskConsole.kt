package org.jetbrains.bazel.ui.console

import com.intellij.build.BuildContentDescriptor
import com.intellij.build.BuildProgressListener
import com.intellij.build.BuildTextConsoleView
import com.intellij.build.BuildViewSettingsProvider
import com.intellij.build.DefaultBuildDescriptor
import com.intellij.build.FilePosition
import com.intellij.build.events.BuildEvent
import com.intellij.build.events.EventResult
import com.intellij.build.events.FailureResult
import com.intellij.build.events.FileMessageEvent
import com.intellij.build.events.MessageEvent
import com.intellij.build.events.OutputBuildEvent
import com.intellij.build.events.OutputId
import com.intellij.build.events.OutputReferenceEvent
import com.intellij.build.events.StartBuildEvent
import com.intellij.build.events.impl.FailureResultImpl
import com.intellij.build.events.impl.FileMessageEventImpl
import com.intellij.build.events.impl.FinishBuildEventImpl
import com.intellij.build.events.impl.FinishEventImpl
import com.intellij.build.events.impl.MessageEventImpl
import com.intellij.build.events.impl.ProgressBuildEventImpl
import com.intellij.build.output.BuildOutputMulticaster.Companion.asMulticaster
import com.intellij.build.output.BuildOutputParserDispatcher
import com.intellij.build.output.BuildOutputText
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.util.causeChain
import kotlinx.coroutines.runBlocking
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.action.SuspendableAction
import org.jetbrains.bazel.config.BazelPluginBundle
import org.jetbrains.bazel.config.BazelPluginConstants
import org.jetbrains.bazel.progress.ConsoleService
import org.jetbrains.bazel.progress.ShowConsole
import org.jetbrains.bazel.progress.TaskConsole
import org.jetbrains.bazel.server.bep.AnsiEscapeCodes
import org.jetbrains.bazel.sync.status.isSyncInProgress
import org.jetbrains.bazel.sync.workspace.snapshot.workspaceSnapshotOrNull
import org.jetbrains.bsp.protocol.TaskId
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.exists

@ApiStatus.Internal
abstract class BaseTaskConsole(
  private val project: Project,
  private val basePath: String,
  private val taskView: BuildProgressListener,
) : TaskConsole {
  companion object {
    private val log = logger<BaseTaskConsole>()
  }

  protected val tasksInProgress: MutableSet<TaskId> = mutableSetOf()
  private val taskFailures: MutableMap<TaskId, MutableSet<Throwable>> = linkedMapOf()
  private val subtaskParentMap: MutableMap<TaskId, TaskId> = linkedMapOf()
  private val subtaskMessageMap: MutableMap<TaskId, String> = linkedMapOf()
  private val outputParsers: MutableMap<TaskId, BuildOutputParserDispatcher> = hashMapOf()
  private val workspaceRoot = Path(basePath)

  protected open val showOutputErrorsAsWarnings: Boolean
    get() = false

  @Synchronized
  override fun startTask(
    taskId: TaskId,
    title: String,
    message: String,
    cancelAction: () -> Unit,
    redoAction: (suspend () -> Unit)?,
    showConsole: ShowConsole,
  ) {
    if (tasksInProgress.add(taskId)) {
      doStartTask(
        taskId,
        BazelPluginBundle.message("console.tasks.title", BazelPluginConstants.BAZEL_DISPLAY_NAME, title),
        message,
        cancelAction,
        redoAction,
        showConsole,
      )
    }
  }

  private fun doStartTask(
    taskId: TaskId,
    title: String,
    message: String,
    cancelAction: () -> Unit,
    redoAction: (suspend () -> Unit)?,
    showConsole: ShowConsole,
  ) {
    val taskDescriptor = DefaultBuildDescriptor(taskId, taskId.taskGroupId, title, basePath, System.currentTimeMillis())
    when (showConsole) {
      ShowConsole.ALWAYS -> {
        taskDescriptor.isActivateToolWindowWhenAdded = true
        taskDescriptor.isActivateToolWindowWhenFailed = true
      }

      ShowConsole.ON_FAIL -> {
        taskDescriptor.isActivateToolWindowWhenAdded = false
        taskDescriptor.isActivateToolWindowWhenFailed = true
      }

      ShowConsole.NEVER -> {
        taskDescriptor.isActivateToolWindowWhenAdded = false
        taskDescriptor.isActivateToolWindowWhenFailed = false
      }
    }
    addRedoActionToDescriptor(taskDescriptor, redoAction)
    addCancelActionToDescriptor(taskId, taskDescriptor, cancelAction)
    disableConsoleSmoothScrolling(taskDescriptor)
    val startEvent = StartBuildEvent.builder(message, taskDescriptor)
      .withBuildViewSettings(object : BuildViewSettingsProvider {
        override fun isSingleBuildConsoleView(): Boolean = true
      })
      .build()
    taskView.onEvent(taskId, startEvent)
  }

  private fun addCancelActionToDescriptor(
    taskId: TaskId,
    taskDescriptor: DefaultBuildDescriptor,
    doCancelAction: () -> Unit,
  ) {
    val cancelAction = CancelAction(doCancelAction, taskId)
    taskDescriptor.withAction(cancelAction)
  }

  private fun addRedoActionToDescriptor(taskDescriptor: DefaultBuildDescriptor, redoAction: (suspend () -> Unit)? = null) {
    val action = calculateRedoAction(redoAction)
    taskDescriptor.withAction(action)
  }

  // Smooth scrolling doesn't work so nice with Bazel with PTY which adds and removes several lines at a time
  private fun disableConsoleSmoothScrolling(taskDescriptor: DefaultBuildDescriptor) {
    val customizer = BuildTextConsoleView.EditorCustomizer { editor -> editor.scrollingModel.disableAnimation() }
    val descriptor by lazy(LazyThreadSafetyMode.NONE) {
      val console = BuildTextConsoleView(project, false, emptyList(), listOf(customizer))
      BuildContentDescriptor(console, null, console.component, null).apply {
        isActivateToolWindowWhenAdded = taskDescriptor.isActivateToolWindowWhenAdded
        isActivateToolWindowWhenFailed = taskDescriptor.isActivateToolWindowWhenFailed
      }
    }
    taskDescriptor.withContentDescriptor { descriptor }
  }

  protected abstract fun calculateRedoAction(redoAction: (suspend () -> Unit)?): AnAction

  override fun hasTasksInProgress(): Boolean = tasksInProgress.isNotEmpty()

  @Synchronized
  override fun finishTask(
    taskId: TaskId,
    message: String,
    result: EventResult,
  ) {
    if (tasksInProgress.contains(taskId)) {
      doFinishTask(taskId, message, result)
    }
  }

  private fun doFinishTask(
    taskId: TaskId,
    message: String,
    result: EventResult,
  ) {
    val resultWithoutShownErrors = withoutShownError(taskId, result)
    if (resultWithoutShownErrors is FailureResultImpl) {
      resultWithoutShownErrors.failures.forEach {
        log.warn(it.message, it.error)
        it.error?.let { error ->
          addMessage(taskId, error.stackTraceToString())
        }
      }
    }
    finishChildrenSubtasks(taskId, result)
    closeOutputParser(taskId)
    tasksInProgress.remove(taskId)
    taskFailures.remove(taskId)
    subtaskParentMap.entries.removeAll { findActiveRootTaskId(it.value) == taskId }
    val event = FinishBuildEventImpl(taskId, null, System.currentTimeMillis(), message, resultWithoutShownErrors)
    taskView.onEvent(taskId, event)
  }

  @Synchronized
  override fun startSubtask(
    subtaskId: TaskId,
    message: String,
  ) {
    val rootTaskId = findActiveRootTaskId(subtaskId) ?: return
    val activeTaskId = findActiveTaskId(subtaskId) ?: return
    if (activeTaskId == subtaskId)
      throw IllegalStateException("Cannot restart task $subtaskId")
    doStartSubtask(rootTaskId, activeTaskId, subtaskId, message)
  }

  private fun doStartSubtask(
    rootTaskId: TaskId,
    parentTaskId: TaskId,
    subtaskId: TaskId,
    message: String,
  ) {
    subtaskMessageMap[subtaskId] = message
    subtaskParentMap[subtaskId] = parentTaskId
    val event = ProgressBuildEventImpl(subtaskId, parentTaskId, System.currentTimeMillis(), message, -1, -1, "")
    taskView.onEvent(rootTaskId, event)
  }

  @Synchronized
  override fun finishSubtask(
    subtaskId: TaskId,
    message: String?,
    result: EventResult,
  ) {
    val parentTaskId = subtaskParentMap[subtaskId] ?: return
    val rootTaskId = findActiveRootTaskId(parentTaskId) ?: return
    doFinishSubtask(rootTaskId, subtaskId, message, result)
  }

  private fun doFinishSubtask(
    rootTask: TaskId,
    subtaskId: TaskId,
    message: String?,
    result: EventResult,
  ) {
    val savedMessage = subtaskMessageMap.remove(subtaskId) ?: ""
    val messageToDisplay = message ?: savedMessage

    val resultWithoutShownErrors = withoutShownError(rootTask, result)
    finishChildrenSubtasks(subtaskId, result)
    closeOutputParser(subtaskId)
    val event = FinishEventImpl(subtaskId, null, System.currentTimeMillis(), messageToDisplay, resultWithoutShownErrors)
    taskView.onEvent(rootTask, event)

    subtaskParentMap.remove(subtaskId)
  }

  /** Shows a plain failure when the root task already shows the exception of [result]. */
  private fun withoutShownError(rootTaskId: TaskId, result: EventResult): EventResult {
    val error = (result as? FailureResult)?.failures?.singleOrNull()?.error ?: return result
    return if (registerFailure(rootTaskId, error)) result else FailureResultImpl()
  }

  /**
   * Returns false when the root task already shows [error] or one of its causes.
   * The check includes the causes, because kotlinx.coroutines can rethrow a copy of an exception with the original as the cause.
   */
  private fun registerFailure(rootTaskId: TaskId, error: Throwable): Boolean {
    val failures = taskFailures.getOrPut(rootTaskId) { mutableSetOf() }
    return error.causeChain().none { it in failures } && failures.add(error)
  }

  private fun finishChildrenSubtasks(parentId: TaskId, result: EventResult) {
    subtaskParentMap
      .filterValues { it == parentId }
      .keys
      .forEach {
        finishSubtask(it, null, result)
      }
  }

  @Synchronized
  override fun addDiagnosticMessage(
    taskId: TaskId,
    path: Path?,
    line: Int,
    column: Int,
    message: String,
    description: String?,
    severity: MessageEvent.Kind,
    error: Throwable?,
  ) {
    if (message.isBlank()) return
    val rootTaskId = findActiveRootTaskId(taskId) ?: return
    val activeTaskId = findActiveTaskId(taskId) ?: return
    if (error != null && !registerFailure(rootTaskId, error)) return
    val filePosition = path?.let { FilePosition(path, line, column) }
    doAddDiagnosticMessage(rootTaskId, activeTaskId, filePosition, message, description, severity)
  }

  private fun doAddDiagnosticMessage(
    taskId: TaskId,
    subtaskId: TaskId,
    filePosition: FilePosition?,
    message: String,
    description: String?,
    severity: MessageEvent.Kind,
  ) {
    val event =
      if (filePosition?.path == null) {
        MessageEventImpl(
          subtaskId,
          severity,
          null,
          message,
          description ?: message,
        )
      }
      else {
        FileMessageEventImpl(
          subtaskId,
          severity,
          null,
          message,
          description,
          filePosition,
        )
      }

    taskView.onEvent(taskId, event)
  }

  @Synchronized
  override fun addMessage(taskId: TaskId, message: String) {
    if (message.isEmpty()) return
    val rootTaskId = findActiveRootTaskId(taskId) ?: return
    val activeTaskId = findActiveTaskId(taskId) ?: return
    val outputId = OutputId()
    taskView.onEvent(rootTaskId, OutputBuildEvent.builder(message).withId(outputId).build())
    for (subtaskId in generateSequence(activeTaskId) { subtaskParentMap[it] }.takeWhile { it in subtaskParentMap }) {
      taskView.onEvent(rootTaskId, OutputReferenceEvent.builder(subtaskId, listOf(outputId)).build())
    }
    val outputParser = outputParsers.getOrPut(activeTaskId) {
      val realWorkspaceRoot = runCatching { workspaceRoot.toRealPath() }.getOrDefault(workspaceRoot)
      val parserListener = BuildProgressListener { buildId, event ->
        if (event.isWarningOutsideUserCode(realWorkspaceRoot)) return@BuildProgressListener
        taskView.onEvent(buildId, if (showOutputErrorsAsWarnings) event.errorAsWarning() else event)
      }
      // before the first sync, the execution root is unknown
      val parserRoot = project.workspaceSnapshotOrNull?.bazelInfo?.execRoot ?: workspaceRoot
      BazelOutputParserProvider.createOutputParser(parserRoot, activeTaskId, parserListener.asMulticaster(rootTaskId))
    }
    runBlocking { outputParser.notifyTextAvailable(BuildOutputText.createOutputText(outputId, AnsiEscapeCodes.strip(message))) }
  }

  private fun BuildEvent.isWarningOutsideUserCode(realWorkspaceRoot: Path): Boolean {
    if (this !is FileMessageEvent || kind != MessageEvent.Kind.WARNING) return false
    val path = filePosition.path ?: return false
    return !path.exists() || !path.startsWith(realWorkspaceRoot)
  }

  private fun BuildEvent.errorAsWarning(): BuildEvent {
    if (this !is MessageEvent || kind != MessageEvent.Kind.ERROR) return this
    return MessageEvent.builder(message, MessageEvent.Kind.WARNING)
      .withId(id)
      .withParentId(parentId)
      .withTime(eventTime)
      .withHint(hint)
      .withDescription(description)
      .withGroup(group)
      .withOutputIds(outputIds)
      .withFilePosition((this as? FileMessageEvent)?.filePosition)
      .build()
  }

  private fun closeOutputParser(taskId: TaskId) {
    val outputParser = outputParsers.remove(taskId) ?: return
    runBlocking { outputParser.close() }
  }

  private fun findActiveTaskId(taskId: TaskId): TaskId? {
    var id: TaskId? = taskId
    while (id != null) {
      if (subtaskParentMap.containsKey(id) || tasksInProgress.contains(id))
        return id
      id = id.parent
    }
    return null
  }

  private fun findActiveRootTaskId(taskId: TaskId): TaskId? {
    var id: TaskId? = taskId
    while (id != null) {
      if (tasksInProgress.contains(id))
        return id
      id = id.parent
    }
    return null
  }

  private inner class CancelAction(private val doCancelAction: () -> Unit, private val taskId: TaskId) :
    DumbAwareAction({ BazelPluginBundle.message("cancel.action.text") }, AllIcons.Actions.Suspend) {
    @Volatile
    private var cancelActionActivated = false

    override fun actionPerformed(e: AnActionEvent) {
      cancelActionActivated = true
      doCancelAction()
    }

    override fun update(e: AnActionEvent) {
      e.presentation.isEnabled = !cancelActionActivated && tasksInProgress.contains(taskId)
    }

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT
  }
}

internal class SyncTaskConsole(
  project: Project,
  basePath: String,
  taskView: BuildProgressListener,
) : BaseTaskConsole(project, basePath, taskView) {
  // A few failing targets do not fail the sync, so we don't want to alarm the user with errors.
  override val showOutputErrorsAsWarnings: Boolean
    get() = true

  override fun calculateRedoAction(redoAction: (suspend () -> Unit)?): AnAction =
    object : SuspendableAction({ BazelPluginBundle.message("resync.action.text") }, AllIcons.Actions.Refresh) {
      @Volatile
      private var redoActionActivated = false

      override suspend fun actionPerformed(project: Project, e: AnActionEvent) {
        redoActionActivated = true
        redoAction?.invoke()
      }

      override fun update(project: Project, e: AnActionEvent) {
        e.presentation.isEnabled = !redoActionActivated && redoAction != null && !project.isSyncInProgress() && !project.isBuildInProgress()
      }
    }
}

internal class BuildTaskConsole(
  project: Project,
  basePath: String,
  taskView: BuildProgressListener,
) : BaseTaskConsole(project, basePath, taskView) {
  override fun calculateRedoAction(redoAction: (suspend () -> Unit)?): AnAction =
    object : SuspendableAction({ BazelPluginBundle.message("rebuild.action.text") }, AllIcons.Actions.Compile) {
      @Volatile
      private var redoActionActivated = false

      override suspend fun actionPerformed(project: Project, e: AnActionEvent) {
        redoActionActivated = true
        redoAction?.invoke()
      }

      override fun update(project: Project, e: AnActionEvent) {
        e.presentation.isEnabled = !redoActionActivated && redoAction != null && tasksInProgress.isEmpty()
      }

      override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT
    }
}

internal fun Project.isBuildInProgress() = ConsoleService.getInstance(this).buildConsole.hasTasksInProgress()
