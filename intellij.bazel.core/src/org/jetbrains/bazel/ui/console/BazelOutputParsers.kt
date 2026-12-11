package org.jetbrains.bazel.ui.console

import com.intellij.build.FilePosition
import com.intellij.build.events.MessageEvent
import com.intellij.build.events.StartId
import com.intellij.build.output.BuildOutputMulticaster
import com.intellij.build.output.BuildOutputReplayableLineReader
import com.intellij.build.output.BuildOutputText
import com.intellij.openapi.util.io.toNioPathOrNull
import java.nio.file.Path

internal const val MAX_MESSAGE_LINES = 500

// regex part to match the path
internal const val PATH_PART = """(?:[a-zA-z]:[\/\\])?[^:\r\n]+"""

internal val BazelMessageStart =
  """
    ^                          # start of line
    (?:\(\d\d:\d\d:\d\d\)\s)?  # optional timestamp
    (?:
      [A-Z]+:                  # severity, e.g. INFO: or FAILED:
      | Loading:
      | Analyzing:
      | \[[\d,]+\s/\s[\d,]+]   # action progress, e.g. [12 / 30]
    )
    """.toRegex(RegexOption.COMMENTS)

internal suspend fun BuildOutputReplayableLineReader.readLinesWhile(
  limit: Int = MAX_MESSAGE_LINES,
  predicate: (String) -> Boolean,
): List<BuildOutputText> {
  val lines = ArrayList<BuildOutputText>()
  while (lines.size < limit) {
    val line = readLine() ?: break
    if (!predicate(line.text)) {
      pushBack(1) // give back the line that ends the message, so that the next parser reads it
      break
    }
    lines.add(line)
  }
  return lines
}

internal fun filePosition(executionRoot: Path, path: String, line: String, column: String): FilePosition? {
  val file = executionRoot.resolve(path.trim().toNioPathOrNull() ?: return null)
  return FilePosition(runCatching { file.toRealPath() }.getOrDefault(file), line.toInt() - 1, column.toInt() - 1)
}

internal fun BuildOutputMulticaster.notifyMessage(
  taskId: StartId,
  kind: MessageEvent.Kind,
  title: String,
  lines: List<BuildOutputText>,
  position: FilePosition?,
) {
  notifyBuildEvent(
    MessageEvent.builder(title, kind)
      .withParentId(taskId)
      .withOutputIds(lines.flatMap { it.ids })
      .withFilePosition(position)
      .build()
  )
}
