package org.jetbrains.bazel.ui.console

import com.intellij.build.events.MessageEvent
import com.intellij.build.events.StartId
import com.intellij.build.output.BuildOutputLineParser
import com.intellij.build.output.BuildOutputMulticaster
import com.intellij.build.output.BuildOutputReplayableLineReader
import com.intellij.build.output.BuildOutputText
import java.nio.file.Path

internal class IntelliJJvmRulesRunnerOutputParser(private val executionRoot: Path) : BuildOutputLineParser {
  private val HeadlineRegex = Regex(
    """
      ^
      \s*
      (?<runner>[A-Za-z0-9\s._-]+[Rr][Uu][Nn][Nn][Ee][Rr]): # headline must contain 'runner' with any casing
      \s*
      (?<severity>\S+):
      \s*
      (?<message>.*)
      $
      """.trimIndent(),
    option = RegexOption.COMMENTS,
  )
  private val LocationLineRegex = Regex(
    """
      ^
      \s*
      (?<path>\S(?:.*\S)?)
      :
      (?<line>\d+):(?<column>\d+)
      \s*
      $
      """.trimIndent(),
    option = RegexOption.COMMENTS,
  )

  override suspend fun parse(
    line: BuildOutputText,
    reader: BuildOutputReplayableLineReader,
    taskId: StartId,
    multicaster: BuildOutputMulticaster,
  ): Boolean {
    val headlineMatch = HeadlineRegex.matchEntire(line.text) ?: return false
    val kind = when (headlineMatch.groupValues[2]) {
      "Error" -> MessageEvent.Kind.ERROR
      "Warning" -> MessageEvent.Kind.WARNING
      else -> return false
    }
    val details = reader.readLinesWhile(limit = MAX_MESSAGE_LINES - 1) { !LocationLineRegex.matches(it) && !HeadlineRegex.matches(it) }
    val locationLine = reader.readLine()
    val locationMatch = locationLine?.let { LocationLineRegex.matchEntire(it.text) }
    if (locationMatch == null) {
      reader.pushBack(details.size + 1)
      return false
    }
    val (path, lineNumber, column) = locationMatch.destructured
    val position = filePosition(executionRoot, path, lineNumber, column)
    multicaster.notifyMessage(taskId, kind, headlineMatch.groupValues[3], listOf(line) + details + locationLine, position)
    return true
  }
}

internal class IntelliJJvmRulesRunnerOutputParserProvider : BazelOutputParserProvider {
  override fun create(executionRoot: Path): BuildOutputLineParser = IntelliJJvmRulesRunnerOutputParser(executionRoot)
}
