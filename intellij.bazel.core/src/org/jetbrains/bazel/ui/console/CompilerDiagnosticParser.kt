package org.jetbrains.bazel.ui.console

import com.intellij.build.events.MessageEvent
import com.intellij.build.events.StartId
import com.intellij.build.output.BuildOutputLineParser
import com.intellij.build.output.BuildOutputMulticaster
import com.intellij.build.output.BuildOutputReplayableLineReader
import com.intellij.build.output.BuildOutputText
import java.nio.file.Path

internal class CompilerDiagnosticParser(private val executionRoot: Path) : BuildOutputLineParser {
  // Example:
  // server/DiagnosticsServiceTest.kt:12:18: error: type mismatch: inferred type is String but Int was expected
  private val DiagnosticHeader =
    """
      ^                # start of line
      ($PATH_PART)     # file path (1)
      :(\d+)           # line number (2)
      (?::(\d+))?      # optional column number (3)
      :\               # ": " separator
      ([a-zA-Z\ ]+):\  # level (4)
      (.*)             # actual error message (5)
      $                # end of line
      """.toRegex(RegexOption.COMMENTS)

  private val IssuePositionMarker = """^\s*\^+\s*$""".toRegex() // any number of ^ surrounded by whitespace only

  private val IndentedLine = """^\s+.*""".toRegex()

  override suspend fun parse(
    line: BuildOutputText,
    reader: BuildOutputReplayableLineReader,
    taskId: StartId,
    multicaster: BuildOutputMulticaster,
  ): Boolean {
    val match = DiagnosticHeader.matchEntire(line.text) ?: return false
    val (path, lineNumber, column, level, message) = match.destructured
    val kind = when (level) {
      "warning" -> MessageEvent.Kind.WARNING
      "error", "fatal error" -> MessageEvent.Kind.ERROR
      else -> return false
    }
    val details = reader.readDetails()
    val markerColumn = details.firstOrNull { IssuePositionMarker.matches(it.text) }?.text?.indexOf('^')?.plus(1)
    val position = filePosition(executionRoot, path, lineNumber, column.ifEmpty { markerColumn?.toString() ?: "1" })
    multicaster.notifyMessage(taskId, kind, message, listOf(line) + details, position)
    return true
  }

  private suspend fun BuildOutputReplayableLineReader.readDetails(): List<BuildOutputText> {
    val lines = readLinesWhile(limit = 30) { !DiagnosticHeader.matches(it) && !BazelMessageStart.containsMatchIn(it) }
    val afterMarker = lines.indexOfFirst { IssuePositionMarker.matches(it.text) } + 1
    val end = afterMarker + lines.drop(afterMarker).takeWhile { IndentedLine.matches(it.text) }.size
    pushBack(lines.size - end)
    return lines.subList(0, end)
  }
}

internal class CompilerDiagnosticParserProvider : BazelOutputParserProvider {
  override fun create(executionRoot: Path): BuildOutputLineParser = CompilerDiagnosticParser(executionRoot)
}
