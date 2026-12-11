package org.jetbrains.bazel.ui.console

import com.intellij.build.events.MessageEvent
import com.intellij.build.events.StartId
import com.intellij.build.output.BuildOutputLineParser
import com.intellij.build.output.BuildOutputMulticaster
import com.intellij.build.output.BuildOutputReplayableLineReader
import com.intellij.build.output.BuildOutputText
import java.nio.file.Path

internal class BazelOutputMessageParser(private val executionRoot: Path) : BuildOutputLineParser {
  private val MessageInOutput =
    """
      ^                         # start of line
      (?:\(\d\d:\d\d:\d\d\)\s)? # optional timestamp
      (ERROR|WARNING):\s*       # severity
      (.*)                      # message
      $                         # end of line
      """.toRegex(RegexOption.COMMENTS)

  private val FileInOutput =
    """
      ^\s*                        # start of line
      File\s*"(?<file>[^"]*)",    # file path
      \s*line\s*(?<line>\d+),     # line number
      \s*column\s*(?<char>\d+)    # caret position
      .*$                         # the rest
    """.toRegex(RegexOption.COMMENTS)

  private val FileBasedError =
    """
      ^                           # start of line
      (?<file>$PATH_PART)         # file path
      :(?<line>\d+)               # line number
      :(?<char>\d+)               # caret position
      :\s*(?<message>.+?)\s*$     # error message
      """.toRegex(RegexOption.COMMENTS)

  override suspend fun parse(
    line: BuildOutputText,
    reader: BuildOutputReplayableLineReader,
    taskId: StartId,
    multicaster: BuildOutputMulticaster,
  ): Boolean {
    val (severity, message) = MessageInOutput.matchEntire(line.text)?.destructured ?: return false
    val details = reader.readLinesWhile { !BazelMessageStart.containsMatchIn(it) }
    reader.pushBack(details.size)

    val fileBasedError = FileBasedError.matchEntire(message)
    val fileInOutput = details.mapNotNull { FileInOutput.matchEntire(it.text) }.lastOrNull()
    val title = when {
      fileBasedError != null -> checkNotNull(fileBasedError.groups["message"]).value
      fileInOutput != null -> details.last { it.text.isNotBlank() }.text.trim()
      else -> message
    }
    val position = (fileBasedError ?: fileInOutput)?.let {
      filePosition(executionRoot, checkNotNull(it.groups["file"]).value, checkNotNull(it.groups["line"]).value, checkNotNull(it.groups["char"]).value)
    }
    val kind = if (severity == "ERROR") MessageEvent.Kind.ERROR else MessageEvent.Kind.WARNING
    multicaster.notifyMessage(taskId, kind, title, listOf(line) + details, position)
    return true
  }
}

internal class BazelOutputMessageParserProvider : BazelOutputParserProvider {
  override fun create(executionRoot: Path): BuildOutputLineParser = BazelOutputMessageParser(executionRoot)
}
