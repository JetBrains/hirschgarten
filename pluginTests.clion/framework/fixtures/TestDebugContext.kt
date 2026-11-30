package org.jetbrains.bazel.fixtures

import com.intellij.build.events.MessageEvent
import com.intellij.openapi.project.Project
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.run.debugInfo.DebugPreparationContext
import org.jetbrains.bsp.protocol.TaskGroupId
import org.jetbrains.bsp.protocol.TaskId

internal suspend fun <T> withTestDebugContext(
  project: Project,
  label: Label,
  body: suspend context(DebugPreparationContext) () -> T,
): Pair<List<TestEvent>, T> {
  val ctx = TestDebugContext(project, label)
  val result = body(ctx)
  return ctx.events to result
}

private class TestDebugContext(
  override val project: Project,
  override val label: Label,
) : DebugPreparationContext {

  override val taskId: TaskId
    get() = TaskGroupId("test").task("task")

  val events: MutableList<TestEvent> = mutableListOf()

  override fun reportWarning(message: String, description: String?) {
    events += TestEvent(MessageEvent.Kind.WARNING, message, description)
  }

  override suspend fun <T> subtask(title: String, body: suspend context(DebugPreparationContext) () -> T): T = body(this)
}
