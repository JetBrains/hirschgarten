package org.jetbrains.bazel.clion

import com.intellij.testFramework.common.timeoutRunBlocking
import com.jetbrains.cidr.lang.workspace.compiler.OCCompilerId
import org.jetbrains.bazel.assertions.assertNotNull
import org.jetbrains.bazel.assertions.assertThat
import org.jetbrains.bazel.assertions.assertVfsLoads
import org.jetbrains.bazel.assertions.findCompilerSetting
import org.jetbrains.bazel.assertions.findResolveConfigurations
import org.jetbrains.bazel.config.rootDir
import org.jetbrains.bazel.fixtures.CcTestApplication
import org.jetbrains.bazel.fixtures.clionBazelArchiveProjectFixture
import org.jetbrains.bazel.isMacOS
import org.jetbrains.bazel.platformClangCompiler
import org.jetbrains.bazel.test.framework.expectedWarnings
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.target.targetStorage
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import org.assertj.core.api.Assertions.assertThat as assertThatGeneric

private val EXPECTED_WARNINGS = expectedWarnings {
  expect {
    equalTo("`rules_proto` is deprecated and should be replaced by `protobuf` version at least 27.0")
  }
}

@CcTestApplication
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class EnvoyProxyTest {

  private val project by clionBazelArchiveProjectFixture(
    "@cc_test_project_envoyproxy_envoy//:archive",
    waitForSymbols = false,
    buildProject = true,
    expectedWarnings = EXPECTED_WARNINGS,
  ) {
    if (isMacOS()) {
      addBuildFlags("--override_repository=+envoy_build_config_ext+envoy_build_config=ci/osx-build-config")
    }

    addBuildFlags("--workspace_status_command=true")
    deriveTargetsFromDirectories(false)
    addTargets("//source/exe:envoy-static")
  }

  @Test
  fun testVfsRoots() = project.assertVfsLoads()

  @Test
  fun testMainEntry(): Unit = timeoutRunBlocking {
    val compilerSettings = project.findCompilerSetting("source/exe/main.cc")

    // CARES_STATICLIB comes from the defines of the transitive dependency @c-ares
    assertThat(compilerSettings)
      .hasCompiler(platformClangCompiler())
      .containsSwitches("-std=c++20", "-DENVOY_HANDLE_SIGNALS", "-DENVOY_ENABLE_QUIC", "-DCARES_STATICLIB")
      .containsWorkspaceHeader("source/exe/main_common.h", project)
      .containsHeaders("absl/strings/string_view.h")
  }

  @Test
  @EnabledOnOs(OS.MAC)
  fun testAppleDnsResolver(): Unit = timeoutRunBlocking {
    // the sources of this target are in a select() that applies only on macOS
    assertThatGeneric(targetsFor("source/extensions/network/dns_resolver/apple/apple_dns_impl.cc"))
      .containsExactly(Label.parse("//source/extensions/network/dns_resolver/apple:config"))

    val compilerSettings = project.findCompilerSetting("source/extensions/network/dns_resolver/apple/apple_dns_impl.cc")
    assertThat(compilerSettings)
      .hasCompiler(OCCompilerId.APPLE_CLANG)
      .containsSwitches("-D__APPLE_USE_RFC_3542")
      .containsWorkspaceHeader("source/extensions/network/dns_resolver/apple/apple_dns_impl.h", project)
      .containsWorkspaceHeader("envoy/network/dns.h", project)
      .containsHeaders("dns_sd.h", "absl/container/node_hash_map.h")
  }

  @Test
  fun testLuaLibrary(): Unit = timeoutRunBlocking {
    val compilerSettings = project.findCompilerSetting("source/extensions/filters/common/lua/lua.cc")

    // the defines of a dependency of only the main entry do not leak into the settings of other targets
    assertThat(compilerSettings)
      .containsSwitches("-std=c++20")
      .doesNotContainSwitches("-DCARES_STATICLIB")
      .containsWorkspaceHeader("source/extensions/filters/common/lua/lua.h", project)
      .containsHeaders("lua.hpp")
  }

  @Test
  fun testGeneratedProtoHeaders(): Unit = timeoutRunBlocking {
    val compilerSettings = project.findCompilerSetting("source/extensions/filters/http/lua/lua_filter.cc")

    // the local module envoy_api in api/ generates these headers
    assertThat(compilerSettings)
      .containsHeaders("envoy/extensions/filters/http/lua/v3/lua.pb.h")
      .containsCachedHeaders("envoy/extensions/filters/http/lua/v3/lua.pb.h", project, symlink = false)
      .containsHeaders("envoy/extensions/filters/http/lua/v3/lua.pb.validate.h")
      .containsCachedHeaders("envoy/extensions/filters/http/lua/v3/lua.pb.validate.h", project, symlink = false)
  }

  @Test
  fun testHeaderHasOnlyTheSyncedTarget(): Unit = timeoutRunBlocking {
    // the target //envoy/network:dns_interface_with_external_headers also has this header, but envoy-static does not depend on it
    assertThatGeneric(targetsFor("envoy/network/dns.h")).containsExactly(Label.parse("//envoy/network:dns_interface"))
  }

  @Test
  fun testFileOutsideOfTheSyncedTargetsHasNoConfiguration(): Unit = timeoutRunBlocking {
    assertThatGeneric(targetsFor("test/common/http/codec_client_test.cc")).isEmpty()
    assertThatGeneric(project.findResolveConfigurations("test/common/http/codec_client_test.cc")).isEmpty()
  }

  private fun targetsFor(relativePath: String): List<Label> {
    val file = project.rootDir.findFileByRelativePath(relativePath).assertNotNull()
    return project.targetStorage.getTargetsForFile(file)
  }
}
