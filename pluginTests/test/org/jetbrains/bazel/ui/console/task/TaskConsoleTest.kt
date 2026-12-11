package org.jetbrains.bazel.ui.console.task

import com.intellij.build.BuildProgressListener
import com.intellij.build.events.BuildEvent
import com.intellij.build.events.MessageEvent.Kind
import com.intellij.build.events.OutputBuildEvent
import com.intellij.build.events.OutputReferenceEvent
import com.intellij.build.events.impl.FileMessageEventImpl
import com.intellij.build.events.impl.FinishBuildEventImpl
import com.intellij.build.events.impl.FinishEventImpl
import com.intellij.build.events.impl.ProgressBuildEventImpl
import com.intellij.build.events.impl.StartBuildEventImpl
import com.intellij.build.events.impl.SuccessResultImpl
import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.SystemInfo
import com.intellij.testFramework.junit5.TestDisposable
import com.intellij.testFramework.junit5.fixture.projectFixture
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldContainExactly
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bsp.protocol.TaskGroupId
import org.jetbrains.bsp.protocol.TaskId
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.absolutePathString
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.reflect.KClass

private abstract class TestableEvent(
  open val eventType: KClass<*>,
  open val id: TaskId?,
  open val message: String,
)

private data class TestableBuildEvent(
  override val eventType: KClass<*>,
  override val id: TaskId?,
  val parentId: TaskId?,
  override val message: String,
) : TestableEvent(eventType, id, message)

private data class TestableDiagnosticEvent(
  override val id: TaskId?,
  override val message: String,
  val severity: Kind,
  val filePositionPath: String,
  val line: Int,
  val column: Int,
) : TestableEvent(
    FileMessageEventImpl::class,
    id,
    message,
  )

private class MockProgressEventListener(parent: Disposable) : BuildProgressListener, Disposable {
  val events: MutableMap<TaskGroupId, List<TestableEvent>> = mutableMapOf()
  private val outputTexts: MutableMap<Any, String> = mutableMapOf()

  init {
    Disposer.register(parent, this)
  }

  override fun onEvent(buildId: Any, event: BuildEvent) {
    addEvent((buildId as TaskId).taskGroupId, sanitizeEvent(event))
  }

  private fun addEvent(groupId: TaskGroupId, event: TestableEvent) {
    event.let {
      events.merge(groupId, listOf(event)) { acc, x -> acc + x }
    }
  }

  private fun sanitizeEvent(eventToSanitize: BuildEvent): TestableEvent =
    when (eventToSanitize) {
      is OutputBuildEvent -> {
        outputTexts[eventToSanitize.id] = eventToSanitize.message
        TestableBuildEvent(
          OutputBuildEvent::class,
          null,
          eventToSanitize.parentId as TaskId?,
          eventToSanitize.message,
        )
      }

      is OutputReferenceEvent ->
        TestableBuildEvent(
          OutputReferenceEvent::class,
          null,
          eventToSanitize.parentId as TaskId?,
          eventToSanitize.outputIds.joinToString("") { outputTexts.getValue(it) },
        )

      is FileMessageEventImpl ->
        TestableDiagnosticEvent(
          eventToSanitize.parentId as TaskId?,
          eventToSanitize.message,
          eventToSanitize.kind,
          eventToSanitize.filePosition.path!!.absolutePathString(),
          eventToSanitize.filePosition.startLine,
          eventToSanitize.filePosition.startColumn,
        )

      else ->
        TestableBuildEvent(
          eventToSanitize::class,
          eventToSanitize.id as TaskId?,
          eventToSanitize.parentId as TaskId?,
          eventToSanitize.message,
        )
    }

  override fun dispose() {}
}

@BazelTestApplication
class TaskConsoleTest {
  @TestDisposable
  lateinit var disposable: Disposable

  private val project by projectFixture()

  @Test
  fun `should start the task, start 3 subtasks, put 2 messages and for each subtask and finish the task (the happy path)`() {
    // given
    val buildProcessListener = MockProgressEventListener(disposable)
    val basePath = "/project/"

    val taskGroupId = TaskGroupId("group")
    val task = taskGroupId.task("task")
    val subtask1 = task.subTask("subtask1")
    val subtask2 = task.subTask("subtask2")
    val subtask3 = task.subTask("subtask3")

    // when
    val taskConsole = TestTaskConsole(project, buildProcessListener, basePath)

    taskConsole.addMessage(taskGroupId.task("task before start"), "message before start - should be omitted\n")

    taskConsole.startTask(task, "Task", "Testing...")

    taskConsole.startSubtask(subtask1, "Starting subtask 1")
    taskConsole.addMessage(subtask1, "message 1\n")
    taskConsole.addMessage(subtask1, "message 2\n")
    taskConsole.finishSubtask(subtask1, "Subtask 1 finished")

    taskConsole.startSubtask(subtask2, "Starting subtask 2")
    taskConsole.addMessage(subtask2, "message 3\n")
    taskConsole.addMessage(subtask2, "message 4\n")

    taskConsole.startSubtask(subtask3, "Starting subtask 3")
    taskConsole.addMessage(subtask3, "message 5\n")
    taskConsole.addMessage(subtask3, "message 6\n")

    taskConsole.finishSubtask(subtask2, "Subtask 2 finished")
    taskConsole.finishSubtask(subtask3, "Subtask 3 finished")

    taskConsole.finishTask(task, "Finished!", SuccessResultImpl())

    // then
    buildProcessListener.events shouldContainExactly
      mapOf(
        taskGroupId to
          listOf(
            TestableBuildEvent(StartBuildEventImpl::class, task, null, "Testing..."),
            TestableBuildEvent(ProgressBuildEventImpl::class, subtask1, task, "Starting subtask 1"),
            TestableBuildEvent(OutputBuildEvent::class, null, null, "message 1\n"),
            TestableBuildEvent(OutputReferenceEvent::class, null, subtask1, "message 1\n"),
            TestableBuildEvent(OutputBuildEvent::class, null, null, "message 2\n"),
            TestableBuildEvent(OutputReferenceEvent::class, null, subtask1, "message 2\n"),
            TestableBuildEvent(FinishEventImpl::class, subtask1, null, "Subtask 1 finished"),
            TestableBuildEvent(ProgressBuildEventImpl::class, subtask2, task, "Starting subtask 2"),
            TestableBuildEvent(OutputBuildEvent::class, null, null, "message 3\n"),
            TestableBuildEvent(OutputReferenceEvent::class, null, subtask2, "message 3\n"),
            TestableBuildEvent(OutputBuildEvent::class, null, null, "message 4\n"),
            TestableBuildEvent(OutputReferenceEvent::class, null, subtask2, "message 4\n"),
            TestableBuildEvent(ProgressBuildEventImpl::class, subtask3, task, "Starting subtask 3"),
            TestableBuildEvent(OutputBuildEvent::class, null, null, "message 5\n"),
            TestableBuildEvent(OutputReferenceEvent::class, null, subtask3, "message 5\n"),
            TestableBuildEvent(OutputBuildEvent::class, null, null, "message 6\n"),
            TestableBuildEvent(OutputReferenceEvent::class, null, subtask3, "message 6\n"),
            TestableBuildEvent(FinishEventImpl::class, subtask2, null, "Subtask 2 finished"),
            TestableBuildEvent(FinishEventImpl::class, subtask3, null, "Subtask 3 finished"),
            TestableBuildEvent(FinishBuildEventImpl::class, task, null, "Finished!"),
          ),
      )
  }

  @Test
  fun `should start multiple processes and finish them`() {
    val buildProcessListener = MockProgressEventListener(disposable)
    val basePath = "/project/"

    // when
    val group1 = TaskGroupId("group1")
    val group2 = TaskGroupId("group2")
    val group3 = TaskGroupId("group3")
    val taskConsole = TestTaskConsole(project, buildProcessListener, basePath)

    taskConsole.startTask(group1.task("task-1"), "Task 1", "Processing...")
    taskConsole.startTask(group2.task("task-2"), "Task 2", "Processing...")
    taskConsole.startTask(group3.task("task-3"), "Task 3", "Processing...")
    taskConsole.finishTask(group2.task("task-2"), "Task 2 done!", SuccessResultImpl())
    taskConsole.finishTask(group3.task("task-3"), "Task 3 done!", SuccessResultImpl())
    taskConsole.finishTask(group1.task("task-1"), "Task 1 done!", SuccessResultImpl())

    // then
    buildProcessListener.events shouldContainExactly
      mapOf(
        group1 to
          listOf(
            TestableBuildEvent(StartBuildEventImpl::class, group1.task("task-1"), null, "Processing..."),
            TestableBuildEvent(FinishBuildEventImpl::class, group1.task("task-1"), null, "Task 1 done!"),
          ),
        group2 to
          listOf(
            TestableBuildEvent(StartBuildEventImpl::class, group2.task("task-2"), null, "Processing..."),
            TestableBuildEvent(FinishBuildEventImpl::class, group2.task("task-2"), null, "Task 2 done!"),
          ),
        group3 to
          listOf(
            TestableBuildEvent(StartBuildEventImpl::class, group3.task("task-3"), null, "Processing..."),
            TestableBuildEvent(FinishBuildEventImpl::class, group3.task("task-3"), null, "Task 3 done!"),
          ),
      )
  }

  @Test
  fun `should ignore invalid Task events`() {
    val buildProcessListener = MockProgressEventListener(disposable)
    val basePath = "/project/"

    // when
    val group = TaskGroupId("group")
    val taskConsole = TestTaskConsole(project, buildProcessListener, basePath)

    taskConsole.startTask(group.task("task-1"), "Task 1", "Processing...")
    taskConsole.startTask(group.task("task-1"), "Task 1", "This event should be ignored")
    taskConsole.finishTask(group.task("task-77"), "This event should be ignored", SuccessResultImpl())
    taskConsole.finishTask(group.task("task-1"), "Task 1 done!", SuccessResultImpl())
    taskConsole.finishTask(group.task("task-1"), "This event should be ignored", SuccessResultImpl())

    // then
    buildProcessListener.events shouldContainExactly
      mapOf(
        group to
          listOf(
            TestableBuildEvent(StartBuildEventImpl::class, group.task("task-1"), null, "Processing..."),
            TestableBuildEvent(FinishBuildEventImpl::class, group.task("task-1"), null, "Task 1 done!"),
          ),
      )
  }

  @Test
  fun `should display messages correctly`() {
    val buildProcessListener = MockProgressEventListener(disposable)
    val basePath = "/project/"

    // when
    val group = TaskGroupId("group")
    val task = group.task("task")
    val taskConsole = TestTaskConsole(project, buildProcessListener, basePath)

    taskConsole.addMessage(task, "Message 0\n") // should be omitted - task not yet started

    taskConsole.startTask(task, "Task 1", "Task started")
    taskConsole.startSubtask(task.subTask("subtask"), "Subtask started")

    taskConsole.addMessage(task, "Message 1\n")
    taskConsole.addMessage(task, "Message 2\n") // should add new line at the end
    taskConsole.addMessage(task.subTask("subtask"), "Message 3\n") // should send a copy the message to the subtask's parent
    taskConsole.addMessage(task.subTask("nonexistent-task"), "Message 4\n") // should send to parent task
    taskConsole.addMessage(task, "") // should be omitted - empty message
    taskConsole.addMessage(task, "\r\n") // should be kept - the curses output of Bazel moves the cursor over empty lines

    taskConsole.finishSubtask(task.subTask("subtask"), "Subtask finished")
    taskConsole.finishTask(task, "Task finished")

    taskConsole.addMessage(task, "Message 7\n") // should be omitted - task already finished

    // then
    buildProcessListener.events shouldContainExactly
      mapOf(
        group to
          listOf(
            TestableBuildEvent(StartBuildEventImpl::class, task, null, "Task started"),
            TestableBuildEvent(ProgressBuildEventImpl::class, task.subTask("subtask"), task, "Subtask started"),
            TestableBuildEvent(OutputBuildEvent::class, null, null, "Message 1\n"),
            TestableBuildEvent(OutputBuildEvent::class, null, null, "Message 2\n"),
            TestableBuildEvent(OutputBuildEvent::class, null, null, "Message 3\n"),
            TestableBuildEvent(OutputReferenceEvent::class, null, task.subTask("subtask"), "Message 3\n"),
            TestableBuildEvent(OutputBuildEvent::class, null, null, "Message 4\n"),
            TestableBuildEvent(OutputBuildEvent::class, null, null, "\r\n"),
            TestableBuildEvent(FinishEventImpl::class, task.subTask("subtask"), null, "Subtask finished"),
            TestableBuildEvent(FinishBuildEventImpl::class, task, null, "Task finished"),
          ),
      )
  }

  @Test
  fun `should display diagnostic messages correctly`() {
    val basePath = "/project/"
    val fileURI = Path("/home/directory/project/src/test/Start.kt")
    val filePositionPath =
      if (SystemInfo.isWindows) {
        """C:\home\directory\project\src\test\Start.kt"""
      } else {
        "/home/directory/project/src/test/Start.kt"
      }

    val diagnosticListener = MockProgressEventListener(disposable)
    val taskConsole = TestTaskConsole(project, diagnosticListener, basePath)
    val task = TaskGroupId("origin").task("task")

    // when
    taskConsole.startTask(task, "Test", "started")

    taskConsole.addDiagnosticMessage(task, fileURI, 10, 20, "Diagnostic 1", null, Kind.ERROR)
    taskConsole.addDiagnosticMessage(task, fileURI, 10, 20, "Diagnostic 2", null, Kind.WARNING)
    taskConsole.addDiagnosticMessage(task, fileURI, 10, 20, "Diagnostic 3", null, Kind.INFO)

    // blank message, should be omitted
    taskConsole.addDiagnosticMessage(task, fileURI, 10, 20, "\t    \n   ", null, Kind.ERROR)

    // non-existent originId, should be omitted
    taskConsole.addDiagnosticMessage(TaskGroupId("wrong").task("task"), fileURI, 10, 20, "Diagnostic 5", null, Kind.ERROR)

    // negative line and column numbers, should be sent nevertheless
    taskConsole.addDiagnosticMessage(task, fileURI, -4, -8, "Diagnostic 6", null, Kind.ERROR)

    // fileURI without `file://`, should be sent correctly
    taskConsole.addDiagnosticMessage(task, Path("/home/directory/project/src/test/Start.kt"), 10, 20, "Diagnostic 7", null, Kind.WARNING)

    taskConsole.finishTask(task, "finished", SuccessResultImpl())

    // then
    diagnosticListener.events shouldContainExactly
      mapOf(
        TaskGroupId("origin") to
          listOf(
            TestableBuildEvent(StartBuildEventImpl::class, task, null, "started"),
            TestableDiagnosticEvent(
              id = task,
              message = "Diagnostic 1",
              severity = Kind.ERROR,
              filePositionPath = filePositionPath,
              10,
              20,
            ),
            TestableDiagnosticEvent(
              id = task,
              message = "Diagnostic 2",
              severity = Kind.WARNING,
              filePositionPath = filePositionPath,
              10,
              20,
            ),
            TestableDiagnosticEvent(
              id = task,
              message = "Diagnostic 3",
              severity = Kind.INFO,
              filePositionPath = filePositionPath,
              10,
              20,
            ),
            TestableDiagnosticEvent(
              id = task,
              message = "Diagnostic 6",
              severity = Kind.ERROR,
              filePositionPath = filePositionPath,
              -4,
              -8,
            ),
            TestableDiagnosticEvent(
              id = task,
              message = "Diagnostic 7",
              severity = Kind.WARNING,
              filePositionPath = filePositionPath,
              10,
              20,
            ),
            TestableBuildEvent(FinishBuildEventImpl::class, task, null, "finished"),
          ),
      )
  }

  @Test
  fun `should keep only the warnings in the files of the workspace`(@TempDir tempDir: Path) {
    val workspace = tempDir.resolve("workspace").createDirectories()
    workspace.resolve("src").createDirectories().resolve("main.cc").createFile()
    val systemHeader = tempDir.resolve("include").createDirectories().resolve("string.h").createFile()
    val listener = MockProgressEventListener(disposable)
    val taskConsole = TestTaskConsole(project, listener, workspace.toString())
    val task = TaskGroupId("origin").task("task")

    taskConsole.startTask(task, "Test", "started")
    taskConsole.addMessage(task, "src/main.cc:1:1: warning: in the workspace\n")
    taskConsole.addMessage(task, "external/ext+/lib.cc:3:1: warning: in an external repository\n")
    taskConsole.addMessage(task, "$systemHeader:4:1: warning: in a system header\n")
    taskConsole.addMessage(task, "external/ext+/lib.cc:5:1: error: in an external repository\n")
    taskConsole.finishTask(task, "finished", SuccessResultImpl())

    listener.events.getValue(TaskGroupId("origin")).filterIsInstance<TestableDiagnosticEvent>().map { it.message } shouldContainExactly
      listOf("in the workspace", "in an external repository")
  }

  @Test
  fun `should finish subtasks when their root task is finished`() {
    val buildProcessListener = MockProgressEventListener(disposable)
    val basePath = "/project/"

    // when
    val root = TaskGroupId("group").task("root")
    val child = root.subTask("child")
    val grandchild = child.subTask("grandchild")

    val taskConsole = TestTaskConsole(project, buildProcessListener, basePath)

    taskConsole.startTask(root, "Root task", "Root started")
    taskConsole.startSubtask(child, "Child")
    taskConsole.startSubtask(grandchild, "Grandchild")
    taskConsole.addMessage(child, "Message 1\n")
    taskConsole.addMessage(grandchild, "Message 2\n")
    taskConsole.finishTask(root, "Root finished")

    // starting a different root task, under similar ID
    taskConsole.startTask(root, "Root task", "Root started")

    // messages should be sent to restarted task - the children's root task has been finished
    taskConsole.addMessage(child, "Message 3\n")
    taskConsole.addMessage(grandchild, "Message 4\n")

    taskConsole.finishTask(root, "Root finished")

    // then
    buildProcessListener.events shouldContainExactly
      mapOf(
        TaskGroupId("group") to
          listOf(
            TestableBuildEvent(StartBuildEventImpl::class, root, null, "Root started"),
            TestableBuildEvent(ProgressBuildEventImpl::class, child, root, "Child"),
            TestableBuildEvent(ProgressBuildEventImpl::class, grandchild, child, "Grandchild"),
            TestableBuildEvent(OutputBuildEvent::class, null, null, "Message 1\n"),
            TestableBuildEvent(OutputReferenceEvent::class, null, child, "Message 1\n"),
            TestableBuildEvent(OutputBuildEvent::class, null, null, "Message 2\n"),
            TestableBuildEvent(OutputReferenceEvent::class, null, grandchild, "Message 2\n"),
            TestableBuildEvent(OutputReferenceEvent::class, null, child, "Message 2\n"),
            TestableBuildEvent(FinishEventImpl::class, grandchild, null, "Grandchild"),
            TestableBuildEvent(FinishEventImpl::class, child, null, "Child"),
            TestableBuildEvent(FinishBuildEventImpl::class, root, null, "Root finished"),
            TestableBuildEvent(StartBuildEventImpl::class, root, null, "Root started"),
            TestableBuildEvent(OutputBuildEvent::class, null, null, "Message 3\n"),
            TestableBuildEvent(OutputBuildEvent::class, null, null, "Message 4\n"),
            TestableBuildEvent(FinishBuildEventImpl::class, root, null, "Root finished"),
          ),
      )
  }

  @Test
  fun `should start and finish nested subtasks`() {
    val buildProcessListener = MockProgressEventListener(disposable)
    val basePath = "/project/"

    // when
    val root = TaskGroupId("group").task("root")
    val subtask1 = root.subTask("subtask1")
    val subtask2 = subtask1.subTask("subtask2")
    val subtask3 = subtask2.subTask("subtask3")

    val taskConsole = TestTaskConsole(project, buildProcessListener, basePath)

    taskConsole.startTask(root, "Root task", "Root started")
    taskConsole.startSubtask(subtask1, "Subtask 1 started")
    taskConsole.startSubtask(subtask2, "Subtask 2 started")
    taskConsole.startSubtask(subtask3, "Subtask 3 started")
    taskConsole.finishSubtask(subtask3, "Subtask 3 finished")
    taskConsole.finishSubtask(subtask2, "Subtask 2 finished")
    taskConsole.finishSubtask(subtask1, "Subtask 1 finished")
    taskConsole.finishTask(root, "Root finished")

    // then
    buildProcessListener.events shouldContainExactly
      mapOf(
        TaskGroupId("group") to
          listOf(
            TestableBuildEvent(StartBuildEventImpl::class, root, null, "Root started"),
            TestableBuildEvent(ProgressBuildEventImpl::class, subtask1, root, "Subtask 1 started"),
            TestableBuildEvent(ProgressBuildEventImpl::class, subtask2, subtask1, "Subtask 2 started"),
            TestableBuildEvent(ProgressBuildEventImpl::class, subtask3, subtask2, "Subtask 3 started"),
            TestableBuildEvent(FinishEventImpl::class, subtask3, null, "Subtask 3 finished"),
            TestableBuildEvent(FinishEventImpl::class, subtask2, null, "Subtask 2 finished"),
            TestableBuildEvent(FinishEventImpl::class, subtask1, null, "Subtask 1 finished"),
            TestableBuildEvent(FinishBuildEventImpl::class, root, null, "Root finished"),
          ),
      )
  }

  @Test
  fun `should send nested subtask's messages to all its ancestors`() {
    val buildProcessListener = MockProgressEventListener(disposable)
    val basePath = "/project/"

    // when
    val root = TaskGroupId("group").task("root")
    val subtask1 = root.subTask("subtask1")
    val subtask2 = subtask1.subTask("subtask2")
    val subtask3 = subtask2.subTask("subtask3")

    val taskConsole = TestTaskConsole(project, buildProcessListener, basePath)
    taskConsole.startTask(root, "Root task", "Root started")
    taskConsole.startSubtask(subtask1, "Subtask 1 started")
    taskConsole.startSubtask(subtask2, "Subtask 2 started")
    taskConsole.startSubtask(subtask3, "Subtask 3 started")

    taskConsole.addMessage(subtask3, "Message 1\n")
    taskConsole.addMessage(subtask1, "Message 2\n")
    taskConsole.addMessage(root, "Message 3\n")

    taskConsole.finishSubtask(subtask3, "Subtask 3 finished")
    taskConsole.finishSubtask(subtask2, "Subtask 2 finished")
    taskConsole.finishSubtask(subtask1, "Subtask 1 finished")
    taskConsole.finishTask(root, "Root finished")

    // then
    buildProcessListener.events shouldContainExactly
      mapOf(
        TaskGroupId("group") to
          listOf(
            TestableBuildEvent(StartBuildEventImpl::class, root, null, "Root started"),
            TestableBuildEvent(ProgressBuildEventImpl::class, subtask1, root, "Subtask 1 started"),
            TestableBuildEvent(ProgressBuildEventImpl::class, subtask2, subtask1, "Subtask 2 started"),
            TestableBuildEvent(ProgressBuildEventImpl::class, subtask3, subtask2, "Subtask 3 started"),
            TestableBuildEvent(OutputBuildEvent::class, null, null, "Message 1\n"),
            TestableBuildEvent(OutputReferenceEvent::class, null, subtask3, "Message 1\n"),
            TestableBuildEvent(OutputReferenceEvent::class, null, subtask2, "Message 1\n"),
            TestableBuildEvent(OutputReferenceEvent::class, null, subtask1, "Message 1\n"),
            TestableBuildEvent(OutputBuildEvent::class, null, null, "Message 2\n"),
            TestableBuildEvent(OutputReferenceEvent::class, null, subtask1, "Message 2\n"),
            TestableBuildEvent(OutputBuildEvent::class, null, null, "Message 3\n"),
            TestableBuildEvent(FinishEventImpl::class, subtask3, null, "Subtask 3 finished"),
            TestableBuildEvent(FinishEventImpl::class, subtask2, null, "Subtask 2 finished"),
            TestableBuildEvent(FinishEventImpl::class, subtask1, null, "Subtask 1 finished"),
            TestableBuildEvent(FinishBuildEventImpl::class, root, null, "Root finished"),
          ),
      )
  }

  @Test
  fun `should finish subtasks when any of their ancestor subtasks is finished`() {
    val buildProcessListener = MockProgressEventListener(disposable)
    val basePath = "/project/"

    // when
    val root = TaskGroupId("group").task("root")
    val subtask1 = root.subTask("subtask1")
    val subtask2 = subtask1.subTask("subtask2")
    val subtask3 = subtask2.subTask("subtask3")

    val taskConsole = TestTaskConsole(project, buildProcessListener, basePath)

    taskConsole.startTask(root, "Root task", "Root started")
    taskConsole.startSubtask(subtask1, "Subtask 1")
    taskConsole.startSubtask(subtask2, "Subtask 2")
    taskConsole.startSubtask(subtask3, "Subtask 3")
    taskConsole.addMessage(subtask2, "Message 1\n")
    taskConsole.addMessage(subtask3, "Message 2\n")
    taskConsole.finishSubtask(subtask1, "Subtask 1")

    // starting a different ancestor subtask, under similar ID
    taskConsole.startSubtask(subtask1, "Subtask 1 started")

    // messages should go to parent - the children's ancestor subtask has been finished
    taskConsole.addMessage(subtask2, "Message 3\n")
    taskConsole.addMessage(subtask3, "Message 4\n")

    taskConsole.finishSubtask(subtask1, "Subtask 1 finished")
    taskConsole.finishTask(root, "Root finished")

    // then
    buildProcessListener.events shouldContainExactly
      mapOf(
        TaskGroupId("group") to
          listOf(
            TestableBuildEvent(StartBuildEventImpl::class, root, null, "Root started"),
            TestableBuildEvent(ProgressBuildEventImpl::class, subtask1, root, "Subtask 1"),
            TestableBuildEvent(ProgressBuildEventImpl::class, subtask2, subtask1, "Subtask 2"),
            TestableBuildEvent(ProgressBuildEventImpl::class, subtask3, subtask2, "Subtask 3"),
            TestableBuildEvent(OutputBuildEvent::class, null, null, "Message 1\n"),
            TestableBuildEvent(OutputReferenceEvent::class, null, subtask2, "Message 1\n"),
            TestableBuildEvent(OutputReferenceEvent::class, null, subtask1, "Message 1\n"),
            TestableBuildEvent(OutputBuildEvent::class, null, null, "Message 2\n"),
            TestableBuildEvent(OutputReferenceEvent::class, null, subtask3, "Message 2\n"),
            TestableBuildEvent(OutputReferenceEvent::class, null, subtask2, "Message 2\n"),
            TestableBuildEvent(OutputReferenceEvent::class, null, subtask1, "Message 2\n"),
            TestableBuildEvent(FinishEventImpl::class, subtask3, null, "Subtask 3"),
            TestableBuildEvent(FinishEventImpl::class, subtask2, null, "Subtask 2"),
            TestableBuildEvent(FinishEventImpl::class, subtask1, null, "Subtask 1"),
            TestableBuildEvent(ProgressBuildEventImpl::class, subtask1, root, "Subtask 1 started"),
            TestableBuildEvent(OutputBuildEvent::class, null, null, "Message 3\n"),
            TestableBuildEvent(OutputReferenceEvent::class, null, subtask1, "Message 3\n"),
            TestableBuildEvent(OutputBuildEvent::class, null, null, "Message 4\n"),
            TestableBuildEvent(OutputReferenceEvent::class, null, subtask1, "Message 4\n"),
            TestableBuildEvent(FinishEventImpl::class, subtask1, null, "Subtask 1 finished"),
            TestableBuildEvent(FinishBuildEventImpl::class, root, null, "Root finished"),
          ),
      )
  }

  @Test
  fun `should finish subtasks with starting message if a new message is not provided`() {
    // given
    val buildProcessListener = MockProgressEventListener(disposable)
    val basePath = "/project/"

    // when
    val root = TaskGroupId("group").task("root")
    val subtask1 = root.subTask("subtask1")

    val taskConsole = TestTaskConsole(project, buildProcessListener, basePath)

    taskConsole.startTask(root, "Root task", "Root started")
    taskConsole.startSubtask(subtask1, "Subtask 1")
    taskConsole.finishSubtask(subtask1)
    taskConsole.finishTask(root, "Root finished")

    // then
    buildProcessListener.events shouldContainExactly
      mapOf(
        TaskGroupId("group") to
          listOf(
            TestableBuildEvent(StartBuildEventImpl::class, root, null, "Root started"),
            TestableBuildEvent(ProgressBuildEventImpl::class, subtask1, root, "Subtask 1"),
            TestableBuildEvent(FinishEventImpl::class, subtask1, null, "Subtask 1"),
            TestableBuildEvent(FinishBuildEventImpl::class, root, null, "Root finished"),
          ),
      )
  }
}
