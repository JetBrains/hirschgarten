package org.jetbrains.bazel.clion

import com.intellij.testFramework.common.timeoutRunBlocking
import com.jetbrains.cidr.lang.CLanguageKind
import org.jetbrains.bazel.assertions.assertNotNull
import org.jetbrains.bazel.assertions.assertThat
import org.jetbrains.bazel.assertions.assertVfsLoads
import org.jetbrains.bazel.assertions.findCompilerSetting
import org.jetbrains.bazel.assertions.findCompilerSettings
import org.jetbrains.bazel.assertions.findResolveConfigurations
import org.jetbrains.bazel.config.rootDir
import org.jetbrains.bazel.fixtures.CcTestApplication
import org.jetbrains.bazel.fixtures.clionBazelArchiveProjectFixture
import org.jetbrains.bazel.platformClangCompiler
import org.jetbrains.bazel.test.framework.expectedWarnings
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.target.targetStorage
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.assertj.core.api.Assertions.assertThat as assertThatGeneric

private val EXPECTED_WARNINGS = expectedWarnings {
  expect {
    equalTo("`rules_proto` is deprecated and should be replaced by `protobuf` version at least 27.0")
  }
}

@CcTestApplication
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TensorflowTest {

  private val project by clionBazelArchiveProjectFixture(
    "@cc_test_project_tensorflow_tensorflow//:archive",
    waitForSymbols = false,
    buildProject = true,
    expectedWarnings = EXPECTED_WARNINGS,
  ) {
    deriveTargetsFromDirectories(false)

    // tensorflow tags some header libraries in //tensorflow/python with no-ide
    dropNoIde(true)

    addTargets(
      "//tensorflow/c/...",
      "//tensorflow/cc/...",

      // gcs_filesystem.cc includes a header that is not in the open source repository, so it does not compile
      "-//tensorflow/c/experimental/filesystem/plugins/gcs/...",

      // these Python binaries generate test data, thus they pull in all of //tensorflow/python
      "-//tensorflow/c/experimental/saved_model/internal/testdata:gen_saved_models",
      "-//tensorflow/cc/saved_model:testdata/generate_saved_models",
    )
  }

  @Test
  fun testVfsRoots() = project.assertVfsLoads()

  @Test
  fun testCApi(): Unit = timeoutRunBlocking {
    val compilerSettings = project.findCompilerSetting("tensorflow/c/c_api.cc")

    assertThat(compilerSettings)
      .hasCompiler(platformClangCompiler())
      .containsSwitches("-std=c++20", "-DTENSORFLOW_USE_XLA=1")
      .hasDefine("TF_MAJOR_VERSION", "2")
      .containsWorkspaceHeader("tensorflow/c/c_api.h", project)
      .containsHeaders("absl/strings/match.h")
  }

  @Test
  fun testCSource(): Unit = timeoutRunBlocking {
    val compilerSettings = project.findCompilerSetting("tensorflow/c/c_test.c", CLanguageKind.C)

    // the --cxxopt=-std=c++20 of the Linux and macOS configs of tensorflow applies only to C++
    assertThat(compilerSettings)
      .hasCompiler(platformClangCompiler())
      .containsSwitches("-std=c11")
      .doesNotContainSwitches("-std=c++20")
      .containsWorkspaceHeader("tensorflow/c/c_api.h", project)
      .containsHeaders("stdio.h")
  }

  @Test
  fun testGeneratedHeaders(): Unit = timeoutRunBlocking {
    val compilerSettings = project.findCompilerSetting("tensorflow/cc/gradients/array_grad.cc")

    // a tool that tf_gen_op_wrappers_cc builds generates the op wrappers and the proto rules generate the proto headers
    assertThat(compilerSettings)
      .doesNotContainSwitches("-DTENSORFLOW_USE_XLA=1")
      .containsHeaders("tensorflow/cc/ops/array_ops_internal.h")
      .containsCachedHeaders("tensorflow/cc/ops/array_ops_internal.h", project, symlink = false)
      .containsHeaders("tensorflow/core/framework/types.pb.h")
      .containsCachedHeaders("tensorflow/core/framework/types.pb.h", project, symlink = false)
  }

  @Test
  fun testTransitiveDependency(): Unit = timeoutRunBlocking {
    // the target patterns do not match //tensorflow/core/framework:tensor, but //tensorflow/c:c_api depends on it
    val compilerSettings = project.findCompilerSettings("tensorflow/core/framework/tensor.cc")
    assertThatGeneric(compilerSettings).isNotEmpty()

    for (settings in compilerSettings) {
      assertThat(settings)
        .containsWorkspaceHeader("tensorflow/core/framework/tensor.h", project)
        .containsHeaders("unsupported/Eigen/CXX11/Tensor")
    }
  }

  @Test
  fun testFileOutsideOfTheSyncedTargetsHasNoConfiguration(): Unit = timeoutRunBlocking {
    assertThatGeneric(targetsFor("tensorflow/tools/benchmark/benchmark_model.cc")).isEmpty()
    assertThatGeneric(project.findResolveConfigurations("tensorflow/tools/benchmark/benchmark_model.cc")).isEmpty()
  }

  private fun targetsFor(relativePath: String): List<Label> {
    val file = project.rootDir.findFileByRelativePath(relativePath).assertNotNull()
    return project.targetStorage.getTargetsForFile(file)
  }
}
