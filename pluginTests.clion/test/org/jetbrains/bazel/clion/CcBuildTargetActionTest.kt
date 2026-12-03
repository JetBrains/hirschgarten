package org.jetbrains.bazel.clion

import com.intellij.execution.RunManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.Project
import com.intellij.task.ProjectTask
import com.intellij.task.ProjectTaskManager
import com.intellij.task.ProjectTaskRunner
import com.intellij.testFramework.common.timeoutRunBlocking
import com.intellij.testFramework.junit5.fixture.projectFixture
import com.jetbrains.cidr.execution.build.CidrBuildTargetAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.bazel.clion.run.CcRunConfigProjectTaskRunner
import org.jetbrains.bazel.clion.run.removeRunAndTestFlags
import org.jetbrains.bazel.fixtures.CcTestApplication
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.run.config.BazelRunConfiguration
import org.jetbrains.bazel.run.config.bazelRunConfigurationFactory
import org.junit.jupiter.api.Test

@CcTestApplication
class CcBuildTargetActionTest {
  private val project by projectFixture()

  @Test
  fun `the selected configuration builds with the cc runner`(): Unit = timeoutRunBlocking {
    val label = Label.parse("//main:hello")
    withContext(Dispatchers.EDT) {
      val runManager = RunManager.getInstanceAsync(project)
      val settings = runManager.createConfiguration(label.toString(), bazelRunConfigurationFactory)
      (settings.configuration as BazelRunConfiguration).updateTargets(listOf(label))
      runManager.addConfiguration(settings)
      runManager.selectedConfiguration = settings
    }

    val task = TestBuildTargetAction().createBuildTask(project)
    val runner = ProjectTaskRunner.EP_NAME.extensionList.firstOrNull { it.canRun(project, task, null) }
    assertThat(runner).isInstanceOf(CcRunConfigProjectTaskRunner::class.java)
  }

  @Test
  fun `the run and test flags are removed from the build flags`() {
    val flags = listOf(
      "--config=debug",
      "--run_env=FOO=bar",
      "--script_path",
      "/tmp/run.sh",
      "--run_in_cwd",
      "--noverbose_test_summary",
      "--test_verbose_timeout_warnings=true",
      "--test_output=all",
      "-c",
      "dbg",
    )
    assertThat(removeRunAndTestFlags(flags)).containsExactly("--config=debug", "--test_output=all", "-c", "dbg")
  }

  private class TestBuildTargetAction : CidrBuildTargetAction() {
    fun createBuildTask(project: Project): ProjectTask =
      createBuildTask(project, ProjectTaskManager.getInstance(project), getBuildableElements(project))
  }
}
