package org.jetbrains.bazel.sync.workspace.snapshot

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.test.framework.testproject.javaBinary
import org.jetbrains.bazel.test.framework.testproject.javaLibrary
import org.jetbrains.bsp.protocol.BuildTarget
import org.junit.jupiter.api.Test

class ExecutableTargetsIndexTest {
  @Test
  fun `binary depending on library is its executable target`() {
    val idx = ExecutableTargetsIndexBuilder.build(
      listOf(
        javaBinary("//app:bin") { deps("//lib:lib") },
        javaLibrary("//lib:lib"),
      ),
    )
    idx.executableTargetsFor(Label.parse("//lib:lib")).shouldContainExactly(Label.parse("//app:bin"))
  }

  @Test
  fun `library with no dependents has no executable targets`() {
    val idx = ExecutableTargetsIndexBuilder.build(listOf(javaLibrary("//lib:lib")))
    idx.executableTargetsFor(Label.parse("//lib:lib")).shouldBeEmpty()
  }
}
