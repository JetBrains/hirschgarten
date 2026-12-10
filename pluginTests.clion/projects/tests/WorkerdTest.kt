package org.jetbrains.bazel.clion

import com.intellij.testFramework.common.timeoutRunBlocking
import com.jetbrains.cidr.lang.CLanguageKind
import com.jetbrains.cidr.lang.workspace.compiler.OCCompilerId
import org.jetbrains.bazel.assertions.assertThat
import org.jetbrains.bazel.assertions.assertVfsLoads
import org.jetbrains.bazel.assertions.findCompilerSetting
import org.jetbrains.bazel.fixtures.CcTestApplication
import org.jetbrains.bazel.fixtures.clionBazelArchiveProjectFixture
import org.jetbrains.bazel.test.framework.expectedWarnings
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS

private const val CRATE_LOCKFILE_ERROR =
  "Error in fail: crate_universe extension call `crates` is in a non-root module but has no lockfile. Transitive crate_universe " +
  "repositories must ship a `lockfile = ...` because repinning is not supported across module boundaries."

private val EXPECTED_WARNINGS = expectedWarnings {
  expect {
    startsWith("Traceback (most recent call last):")
    contains(CRATE_LOCKFILE_ERROR)
  }
  expect {
    equalTo("error evaluating module extension @@rules_rust+//crate_universe:extension.bzl%crate")
  }
  expect {
    equalTo("Results may be incomplete as 1 extension failed.")
  }
  expect {
    startsWith("Project depends on broken modules; bazel failed to show_repo")
    contains(CRATE_LOCKFILE_ERROR)
  }
}

@CcTestApplication
@EnabledOnOs(OS.LINUX)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WorkerdTest {

  private val project by clionBazelArchiveProjectFixture(
    "@cc_test_project_cloudflare_workerd//:archive",
    waitForSymbols = false,
    buildProject = true,
    expectedWarnings = EXPECTED_WARNINGS,
  )

  @Test
  fun testVfsRoots() = project.assertVfsLoads()

  @Test
  fun testActorCache(): Unit = timeoutRunBlocking {
    val compilerSettings = project.findCompilerSetting("src/workerd/io/actor-cache.c++")

    assertThat(compilerSettings)
      .hasCompiler(OCCompilerId.CLANG)
      .containsSwitches("-Wall", "-Wextra", "-DCHROMIUM_ZLIB_NO_CHROMECONF")
      .containsWorkspaceHeader("workerd/io/actor-storage.h", project)
      .containsHeaders("kj/debug.h", "algorithm")
  }

  @Test
  fun testGeneratedCapnpHeader(): Unit = timeoutRunBlocking {
    val compilerSettings = project.findCompilerSetting("src/workerd/io/actor-cache.c++")

    // wd_capnp_library generates this header from actor-storage.capnp
    assertThat(compilerSettings)
      .containsHeaders("workerd/io/actor-storage.capnp.h")
      .containsCachedHeaders("workerd/io/actor-storage.capnp.h", project, symlink = false)
  }

  @Test
  fun testRustBridgeHeader(): Unit = timeoutRunBlocking {
    val compilerSettings = project.findCompilerSetting("src/rust/kj/ffi.c++")

    // the cxx bridge of the rust crate kj generates this header from http.rs
    assertThat(compilerSettings)
      .containsHeaders("workerd/rust/kj/http.rs.h")
      .containsCachedHeaders("workerd/rust/kj/http.rs.h", project, symlink = false)
  }

  @Test
  fun testCSource(): Unit = timeoutRunBlocking {
    val compilerSettings = project.findCompilerSetting("src/workerd/tests/libreprl/libreprl.c", CLanguageKind.C)

    // the --cxxopt=-std=c++23 of the unix config of workerd applies only to C++
    assertThat(compilerSettings)
      .hasCompiler(OCCompilerId.CLANG)
      .containsSwitches("-std=c23")
      .doesNotContainSwitches("-std=c++23")
      .containsHeaders("stdio.h")
  }
}
