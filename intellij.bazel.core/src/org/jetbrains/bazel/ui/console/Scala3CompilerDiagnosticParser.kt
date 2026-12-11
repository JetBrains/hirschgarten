package org.jetbrains.bazel.ui.console

import com.intellij.build.events.MessageEvent
import com.intellij.build.events.StartId
import com.intellij.build.output.BuildOutputLineParser
import com.intellij.build.output.BuildOutputMulticaster
import com.intellij.build.output.BuildOutputReplayableLineReader
import com.intellij.build.output.BuildOutputText
import java.nio.file.Path

internal class Scala3CompilerDiagnosticParser(private val executionRoot: Path) : BuildOutputLineParser {
  private val DiagnosticHeader =
    """
      ^--\                     # "-- " diagnostic start
      (?:\[E\d+\])?            # "[E008]" optional explanation id
      ([^:]+):                 # (1) type of diagnostic
      ($PATH_PART):(\d+):(\d+) # (2) path, (3) line, (4) column
      [\s-]*$                  # " -----------------" ending
      """.toRegex(RegexOption.COMMENTS)

  // "19 |  def hello: Int" source lines and "   |  Found: String" message lines
  private val DiagnosticLine = """^\s*\d*\s*\|""".toRegex()

  override suspend fun parse(
    line: BuildOutputText,
    reader: BuildOutputReplayableLineReader,
    taskId: StartId,
    multicaster: BuildOutputMulticaster,
  ): Boolean {
    val (type, path, lineNumber, column) = DiagnosticHeader.matchEntire(line.text)?.destructured ?: return false
    val details = reader.readLinesWhile { DiagnosticLine.containsMatchIn(it) }
    // skip the source line and the ^^^ line
    val title = details.drop(2).map { it.text.substringAfter('|').trim() }.firstOrNull { it.isNotEmpty() } ?: type.trim()
    val kind = if (type.contains("Error")) MessageEvent.Kind.ERROR else MessageEvent.Kind.WARNING
    multicaster.notifyMessage(taskId, kind, title, listOf(line) + details, filePosition(executionRoot, path, lineNumber, column))
    return true
  }
}

internal class Scala3CompilerDiagnosticParserProvider : BazelOutputParserProvider {
  override fun create(executionRoot: Path): BuildOutputLineParser = Scala3CompilerDiagnosticParser(executionRoot)
}
