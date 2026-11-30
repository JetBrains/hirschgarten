package org.jetbrains.bazel.tests.performance

import com.intellij.ide.starter.extended.clion.CppTestContext
import com.intellij.ide.starter.extended.clion.LanguageEngine
import com.intellij.ide.starter.extended.clion.configureCLion
import com.intellij.ide.starter.junit5.PerformanceTest
import com.intellij.ide.starter.project.GitProjectInfo
import com.intellij.testFramework.PerformanceUnitTest
import org.jetbrains.bazel.data.BazelProjectConfigurer
import org.jetbrains.bazel.data.CppPluginBazelCases
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import kotlin.io.path.deleteIfExists
import kotlin.io.path.div
import kotlin.io.path.writeText

/**
 * Measures the sync of abseil-cpp in IntelliJ IDEA Ultimate with the C++ plugins.
 * The project, its targets and its build flags are fixed here. The settings of a `[Perf]` build type for another project do not apply.
 *
 * ```sh
 * bazel test //plugins/bazel/integrationTests:integrationTests_test --test_env=JB_TEST_FILTER=org.jetbrains.bazel.tests.performance.CppPerformanceTest --jvmopt=-Didea.performance.tests=true --test_output=errors --nocache_test_results
 * ```
 */
@PerformanceUnitTest
@PerformanceTest
class CppPerformanceTest : BazelSyncPerformanceTest() {

  @TestFactory
  fun `C++ sync performance metrics should be collected during project import`(): List<DynamicTest> {
    val projectName = System.getenv("BAZEL_PERF_PROJECT_NAME") ?: "abseil-cpp"
    return listOf(
      DynamicTest.dynamicTest("C++ sync performance - $projectName") {
        measureSync(projectName, CppPluginBazelCases.withProject(abseilCpp), requiredImporters = listOf("CcWorkspaceImporter")) {
          configureCLion(CppTestContext.CPP_PLUGIN, LanguageEngine.NOVA)
        }
      }
    )
  }
}

/** The CPP-53283 version of abseil-cpp, so that the Bazel and the CLion dashboards measure the same project. */
private val abseilCpp = GitProjectInfo(
  repositoryUrl = "https://github.com/abseil/abseil-cpp.git",
  branchName = "master",
  commitHash = "2065f4ded0558c6f89fee67c8e5228feb4eb960e", // 20260817.0 tag
  isReusable = true,
  configureProjectBeforeUse = { context ->
    BazelProjectConfigurer.configureProjectBeforeUse(context, createProjectView = false)
    (context.resolvedProjectHome / "projectview.bazelproject").writeText("targets:\n  //absl/...\n")
    // Without the CMake project, the IDE does not offer to open the project as a CMake project
    (context.resolvedProjectHome / "CMakeLists.txt").deleteIfExists()
  },
)
