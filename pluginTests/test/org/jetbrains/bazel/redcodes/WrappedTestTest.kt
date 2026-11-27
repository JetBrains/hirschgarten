package org.jetbrains.bazel.redcodes

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.sequences.shouldContain
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.label.ResolvedLabel
import org.jetbrains.bazel.target.allTargetInfos
import org.jetbrains.bazel.target.isWorkspace
import org.jetbrains.bazel.target.targetStorage
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelProjectFixture
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

@BazelTestApplication
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WrappedTestTest {

  // bazel describes `@bazel_tools` as a `local_repository`
  private val project by bazelProjectFixture("redcodes/wrapped_test", bazelVersion = "8.8.2", projectView = ".bazelproject")

  @Test
  fun `test behind custom attribute of wrapper test rule is imported`() {
    // BAZEL-3833 reproduction, originally allTargets() contained only targets reachable from top-level roots
    // where dependency edges are explicitly known.
    val innerTest = Label.parse("//test:wrapped_test_inner")
    val targetStorage = project.targetStorage

    assertSoftly {
      targetStorage.allTargets() shouldContain innerTest
      targetStorage.getExecutableTargetsForTarget(innerTest).shouldContainExactly(innerTest)
    }
  }

  @Test
  fun `targets of bazel_tools are not workspace targets`() {
    val targetStorage = project.targetStorage
    val repoMapping = targetStorage.repoMapping()
    val bazelToolsTargets = targetStorage.allTargetInfos()
      .filter { (it.id as? ResolvedLabel)?.repoName == "bazel_tools" }

    bazelToolsTargets.shouldNotBeEmpty()
    bazelToolsTargets.filter { it.isWorkspace(repoMapping) }.map { it.id }.shouldBeEmpty()
  }
}
