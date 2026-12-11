package org.jetbrains.bazel.ui.console

import com.intellij.build.events.StartId
import com.intellij.build.output.BuildOutputLineParser
import com.intellij.build.output.BuildOutputMulticaster
import com.intellij.build.output.BuildOutputParserDispatcher
import com.intellij.build.output.BuildOutputParserDispatcherImpl
import com.intellij.openapi.extensions.ExtensionPointName
import org.jetbrains.annotations.ApiStatus
import java.nio.file.Path

@ApiStatus.Internal
interface BazelOutputParserProvider {
  fun create(executionRoot: Path): BuildOutputLineParser

  companion object {
    val EP_NAME: ExtensionPointName<BazelOutputParserProvider> = ExtensionPointName("org.jetbrains.bazel.outputParserProvider")

    fun createOutputParser(executionRoot: Path, taskId: StartId, multicaster: BuildOutputMulticaster): BuildOutputParserDispatcher {
      val parsers = EP_NAME.extensionList.map { it.create(executionRoot) }
      return BuildOutputParserDispatcherImpl(taskId, parsers, multicaster, pushBackBufferSize = MAX_MESSAGE_LINES + 1)
    }
  }
}
