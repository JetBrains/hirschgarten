package org.jetbrains.bazel.clion

import com.intellij.testFramework.common.timeoutRunBlocking
import com.intellij.testFramework.junit5.fixture.projectFixture
import com.jetbrains.cidr.lang.CLanguageKind
import com.jetbrains.cidr.lang.workspace.compiler.AppleClangCompilerKind
import com.jetbrains.cidr.lang.workspace.compiler.ClangClCompilerKind
import com.jetbrains.cidr.lang.workspace.compiler.ClangCompilerKind
import com.jetbrains.cidr.lang.workspace.compiler.CompilerSpecificSwitchBuilder
import com.jetbrains.cidr.lang.workspace.compiler.GCCCompilerKind
import com.jetbrains.cidr.lang.workspace.compiler.MSVCCompilerKind
import com.jetbrains.cidr.lang.workspace.compiler.OCCompilerKind
import com.jetbrains.cidr.lang.workspace.compiler.UnknownCompilerKind
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.bazel.clion.workspace.CcCompilerKind
import org.jetbrains.bazel.clion.workspace.CcTargetUtils
import org.jetbrains.bazel.clion.workspace.copts.applyCopts
import org.jetbrains.bazel.clion.workspace.resolveOutputLocation
import org.jetbrains.bazel.fixtures.CC_TEST_BAZEL_INFO
import org.jetbrains.bazel.fixtures.CcProjectBuilder
import org.jetbrains.bazel.fixtures.CcTargetBuilder
import org.jetbrains.bazel.fixtures.CcTestApplication
import org.jetbrains.bazel.fixtures.TestImportContext
import org.jetbrains.bazel.fixtures.ccProject
import org.jetbrains.bazel.fixtures.withTestImportContext
import org.jetbrains.bazel.test.framework.testproject.testProjectBazelInfo
import org.jetbrains.bsp.protocol.BuildTarget
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

private val EXECROOT: Path = CC_TEST_BAZEL_INFO.execRoot

/** Every compiler that takes the GNU spelling, with the two wrapper kinds of the plugin. */
private val GNU = listOf(
  GCCCompilerKind,
  CcCompilerKind.GCC,
  ClangCompilerKind,
  AppleClangCompilerKind,
  CcCompilerKind.CLANG,
)

/** Every compiler that takes the MSVC spelling. */
private val MSVC = listOf(MSVCCompilerKind, ClangClCompilerKind)

@CcTestApplication
class CcCoptsTest {

  private val project by projectFixture()

  @Test
  fun testImplicitIncludesOfClang() {
    val target = implicitIncludeTarget {
      copts(
        "-I", "-include",
        "-include", "lib/with spaces.h",
        "-include", "-Xclang",
        "-includeexternal/sdk/config.h",
        "--include=bazel-out/bin/generated.h",
        "-include-pch", "lib/compiled.pch",
        "-Xlinker", "-include",
        "-Xclang", "-include", "-Xclang", "lib/clang.h",
        "-Wp,-include,lib/preprocessor.h",
        "-Xpreprocessor", "-include", "-Xpreprocessor", "lib/xpreprocessor.h",
        "-include",
      )
      conlyopts("-include", "lib/c-only.h")
      cxxopts("-include", "lib/cpp-only.h")
    }

    assertThat(CcTargetUtils.getImplicitIncludes(target, ClangCompilerKind, CLanguageKind.CPP)).containsExactly(
      "lib/with spaces.h",
      "-Xclang",
      "external/sdk/config.h",
      "bazel-out/bin/generated.h",
      "lib/clang.h",
      "lib/preprocessor.h",
      "lib/xpreprocessor.h",
      "lib/cpp-only.h",
    )
  }

  @Test
  fun testImplicitIncludesOfGccSkipXclang() {
    val target = implicitIncludeTarget {
      copts("-Xclang", "-include", "-Xclang", "lib/clang.h", "-Wp,-include,lib/preprocessor.h")
    }

    for (kind in listOf(GCCCompilerKind, CcCompilerKind.GCC)) {
      assertThat(CcTargetUtils.getImplicitIncludes(target, kind, CLanguageKind.CPP))
        .describedAs("the implicit includes of %s", kind)
        .containsExactly("lib/preprocessor.h")
    }
  }

  @Test
  fun testImplicitIncludesOfCFiles() {
    val target = implicitIncludeTarget {
      copts("-include", "lib/shared.h")
      conlyopts("-include", "lib/c-only.h")
      cxxopts("-include", "lib/cpp-only.h")
    }
    assertThat(CcTargetUtils.getImplicitIncludes(target, GCCCompilerKind, CLanguageKind.C)).containsExactly("lib/shared.h", "lib/c-only.h")
    assertThat(CcTargetUtils.getImplicitIncludes(target, GCCCompilerKind, CLanguageKind.CPP))
      .containsExactly("lib/shared.h", "lib/cpp-only.h")
  }

  @Test
  fun testImplicitIncludesSkipBlankOptionsLikeApplyCopts() {
    val target = implicitIncludeTarget {
      copts(
        "-include", "", "lib/after-blank.h",
        "-I", "", "-include", "lib/after-blank-path.h",
        "-include", "",
      )
    }

    assertThat(CcTargetUtils.getImplicitIncludes(target, GCCCompilerKind, CLanguageKind.CPP))
      .containsExactly("lib/after-blank.h", "lib/after-blank-path.h")
  }

  @Test
  fun testImplicitIncludesOfMsvc() {
    val target = implicitIncludeTarget {
      copts(
        "/FI", "lib/separate.h",
        "/FIlib/joined.h",
        "-FI", "lib/dash.h",
        "/I", "/FIlib/include-dir",
        "-include", "lib/gnu.h",
        "/clang:-includelib/clang-cl-joined.h",
        "-Xclang", "-include", "-Xclang", "lib/clang-cl-cc1.h",
      )
    }

    assertThat(CcTargetUtils.getImplicitIncludes(target, MSVCCompilerKind, CLanguageKind.CPP))
      .containsExactly("lib/separate.h", "lib/joined.h", "lib/dash.h")
  }

  @Test
  fun testImplicitIncludesOfClangCl() {
    val target = implicitIncludeTarget {
      copts(
        "/FIlib/joined.h",
        "/clang:-include", "/clang:lib/clang-separate.h",
        "/clang:-includelib/clang-joined.h",
        "-Xclang", "-include", "-Xclang", "lib/cc1.h",
        "-include", "lib/gnu.h",
      )
    }

    assertThat(CcTargetUtils.getImplicitIncludes(target, ClangClCompilerKind, CLanguageKind.CPP))
      .containsExactly("lib/joined.h", "lib/clang-separate.h", "lib/clang-joined.h", "lib/cc1.h")
  }

  @Test
  fun testImplicitIncludesOfUnknownCompiler() {
    val target = implicitIncludeTarget {
      copts("-include", "lib/header.h")
    }

    assertThat(CcTargetUtils.getImplicitIncludes(target, UnknownCompilerKind, CLanguageKind.CPP)).isEmpty()
  }

  @Test
  fun testImplicitIncludesWithoutRuleContext() {
    val target = implicitIncludeTarget {
      noRuleContext()
    }

    assertThat(CcTargetUtils.getImplicitIncludes(target, GCCCompilerKind, CLanguageKind.CPP)).isEmpty()
  }

  @Test
  fun testResolveImplicitIncludesInSearchOrder(@TempDir workspaceRoot: Path) {
    for (file in listOf("lib/first.h", "lib/quote/lib/first.h", "lib/quote/both.h", "lib/both.h", "lib/in_package.h")) {
      workspaceRoot.resolve(file).apply { parent.createDirectories() }.writeText("")
    }

    val target = implicitIncludeTarget {
      quoteIncludes("lib/quote")
      copts(
        "-include", "lib/first.h",
        "-include", "both.h",
        "-include", "in_package.h",
        "-include", "lib/missing.h",
      )
    }

    val bazelInfo = testProjectBazelInfo(workspaceRoot = workspaceRoot)
    val context = TestImportContext(ccProject(bazelInfo) {}, project)
    val includes = CcTargetUtils.resolveImplicitIncludes(target, GCCCompilerKind, CLanguageKind.CPP) {
      context.resolveOutputLocation(it)
    }

    assertThat(includes).containsExactly(
      workspaceRoot.resolve("lib/first.h"),
      workspaceRoot.resolve("lib/quote/both.h"),
      workspaceRoot.resolve("lib/in_package.h"),
      workspaceRoot.resolve("lib/missing.h"),
    )
  }

  @Test
  fun testDropsBlankOptions() = doTest(
    GNU + MSVC,
    listOf("", "-Wall", "", "", "-Wextra", "-Werror", ""),
    expected = listOf("-Wall", "-Wextra", "-Werror"),
  )

  @Test
  fun testGnuDropsABlankValueWithItsFlag() = doTest(
    GNU,
    listOf("-Wall", "-I", "", "-DFOO"),
    expected = listOf("-Wall", "-DFOO"),
  )

  @Test
  fun testGnuDropsADanglingFlag() = doTest(
    GNU,
    listOf("-Wall", "-I"),
    expected = listOf("-Wall"),
  )

  @Test
  fun testClangKeepsImplicitIncludeOperands() {
    val options = listOf("-include", "-Xclang", "-include-pch", "lib/header.pch", "-Xclang", "-include", "-Xclang", "lib/config.h")
    doTest(listOf(ClangCompilerKind), options, expected = options)
  }

  @Test
  fun testClangClKeepsForwardedImplicitIncludesInPlace() {
    val options = listOf("/clang:-include", "/clang:lib/first.h", "/FIlib/second.h", "-Xclang", "-include", "-Xclang", "lib/third.h")
    doTest(listOf(ClangClCompilerKind), options, expected = options)
  }

  @Test
  fun testGnuExpandsIncludes() = doTest(
    GNU,
    listOf("-I/absolute/path", "-Iinclude/default", "-isysteminclude/system", "-iquoteinclude/quote"),
    expected = listOf(
      "-I" + rooted("/absolute/path"),
      "-I" + rooted("include/default"),
      "-isystem" + rooted("include/system"),
      "-iquote" + rooted("include/quote"),
    ),
  )

  @Test
  fun testGnuExpandsSplitFlags() = doTest(
    GNU,
    listOf(
      "-I", "/absolute/path",
      "-I", "include/default",
      "-isystem", "include/system",
      "-iquote", "include/quote",
    ),
    expected = listOf(
      "-I" + rooted("/absolute/path"),
      "-I" + rooted("include/default"),
      "-isystem" + rooted("include/system"),
      "-iquote" + rooted("include/quote"),
    ),
  )

  @Test
  fun testGnuKeepsSysrootMarker() = doTest(
    GNU,
    listOf(
      "-I=/sysroot/default",
      "-isystem=/sysroot/system",
      "-iquote=/sysroot/quote",
      "-I", "=/sysroot/split",
    ),
    expected = listOf(
      "-I=/sysroot/default",
      "-isystem=/sysroot/system",
      "-iquote=/sysroot/quote",
      "-I=/sysroot/split",
    ),
  )

  @Test
  fun testGnuExpandsSysroot() = doTest(
    GNU - AppleClangCompilerKind,
    listOf("--sysroot=/absolute/path", "--sysroot=path/to/sysroot"),
    expected = listOf(
      "--sysroot=" + rooted("/absolute/path"),
      "--sysroot=" + rooted("path/to/sysroot"),
    ),
  )

  @Test
  fun testAppleClangExpandsSysroot() = doTest(
    listOf(AppleClangCompilerKind),
    listOf("--sysroot=/absolute/path", "--sysroot=path/to/sysroot"),
    expected = listOf(
      "-isysroot", rooted("/absolute/path"),
      "-isysroot", rooted("path/to/sysroot"),
    ),
  )

  @Test
  fun testKeepsDefinesWithSpaces() {
    val defines = listOf(
      """-DSPACE_DEFINE="1 2 3"""",
      "-DSIMPLE_DEFINE=42",
      """-DQUOTED_PATH="path/with spaces/file.h"""",
      """-DPARENS_DEFINE="foo(bar)"""",
    )

    doTest(GNU, defines, expected = defines)
  }

  @Test
  fun testGnuKeepsWarningFlags() = doTest(
    GNU,
    listOf("-Wall", "-Wpedantic", "-Wlogical-op", "-Wpointer-arith", "-Walloca"),
    expected = listOf("-Wall", "-Wpedantic", "-Wlogical-op", "-Wpointer-arith", "-Walloca"),
  )

  @Test
  fun testGnuExpandsXclangInclude() = doTest(
    GNU,
    listOf("-Xclang", "-isystem", "-Xclang", "external/sdk/include"),
    expected = listOf("-Xclang", "-isystem" + rooted("external/sdk/include")),
  )

  @Test
  fun testGnuAccumulatesForwardedOption() = doTest(
    GNU,
    listOf("-Wall", "-Wp,-Werror", "-Xclang", "-fmodule-map-file=module.modulemap", "-Werror"),
    expected = listOf("-Wall", "-Werror", "-Wp,-Werror", "-Xclang", "-fmodule-map-file=module.modulemap"),
  )

  @Test
  fun testGnuExpandsWpInclude() = doTest(
    GNU,
    listOf("-Wp,-I,include/foo", "-Wall"),
    expected = listOf("-Wall", "-Wp,-I" + rooted("include/foo")),
  )

  @Test
  fun testGnuDropsDanglingForwarder() = doTest(
    GNU,
    listOf("-Wall", "-Xclang"),
    expected = listOf("-Wall"),
  )

  @Test
  fun testGnuExpandsXarchInclude() = doTest(
    GNU,
    listOf("-Xarch_x86_64", "-isystem", "-Xarch_x86_64", "external/sdk/include", "-Xarch_host", "-Ihost/inc"),
    expected = listOf(
      "-Xarch_x86_64", "-isystem" + rooted("external/sdk/include"),
      "-Xarch_host", "-I" + rooted("host/inc"),
    ),
  )

  @Test
  fun testGnuExpandsOpenmpTargetInclude() = doTest(
    GNU,
    listOf("-Xopenmp-target", "-I", "-Xopenmp-target", "gen/inc", "-Xopenmp-target=nvptx64", "-isystemsdk/inc"),
    expected = listOf(
      "-Xopenmp-target", "-I" + rooted("gen/inc"),
      "-Xopenmp-target=nvptx64", "-isystem" + rooted("sdk/inc"),
    ),
  )

  @Test
  fun testGnuExpandsXclangasInclude() = doTest(
    GNU,
    listOf("-Xclangas", "-I", "-Xclangas", "asm/inc"),
    expected = listOf("-Xclangas", "-I" + rooted("asm/inc")),
  )

  @Test
  fun testClangClExpandsIncludes() = doTest(
    listOf(ClangClCompilerKind),
    listOf(
      "/I/absolute/path_msvc",
      "/Iinclude/default_msvc",
      "/clang:-I/absolute/path",
      "/clang:-Iinclude/default",
      "/clang:-isysteminclude/system",
      "/clang:-iquoteinclude/quote",
      "/clang:-iquote", "/clang:include/quote2",  // clang-cl allows to specify it in two arguments
    ),
    expected = listOf(
      "-I" + rooted("/absolute/path_msvc"),
      "-I" + rooted("include/default_msvc"),
      "-I" + rooted("/absolute/path"),
      "-I" + rooted("include/default"),
      "/clang:-isystem" + rooted("include/system"),
      "/clang:-iquote" + rooted("include/quote"),
      "/clang:-iquote" + rooted("include/quote2"),
    ),
  )

  @Test
  fun testMsvcExpandsIncludes() = doTest(
    listOf(MSVCCompilerKind),
    listOf(
      "/I/absolute/path",
      "/Iinclude/default",
      "/external:I/absolute/path",
      "/external:Iinclude/default",
    ),
    expected = listOf(
      "/I" + rooted("/absolute/path"),
      "/I" + rooted("include/default"),
      "/I" + rooted("/absolute/path"),
      "/I" + rooted("include/default"),
    ),
  )

  @Test
  fun testMsvcExpandsDashIncludes() = doTest(
    listOf(MSVCCompilerKind),
    listOf("-Iinclude/default", "-external:Iinclude/system"),
    expected = listOf("/I" + rooted("include/default"), "/I" + rooted("include/system")),
  )

  @Test
  fun testKeepsOptionsOfAnUnknownCompiler() {
    val options = listOf("-Iinclude/default", "--sysroot=path/to/sysroot")

    doTest(listOf(UnknownCompilerKind), options, expected = options)
  }

  private fun implicitIncludeTarget(configure: CcTargetBuilder.() -> Unit): BuildTarget = CcProjectBuilder().ccLibrary {
    label("//lib:lib")
    noToolchain()
    configure()
  }

  private fun doTest(compilers: List<OCCompilerKind>, copts: List<String>, expected: List<String>) = timeoutRunBlocking {
    for (compiler in compilers) {
      val (ctx, switches) = withTestImportContext(ccProject {}, project) {
        CompilerSpecificSwitchBuilder.getBuilder(compiler).apply { applyCopts(compiler, copts) }.buildRaw()
      }

      assertThat(ctx.events).isEmpty()
      assertThat(switches).describedAs("the switches of %s", compiler).containsExactlyElementsOf(expected)
    }
  }
}

private fun rooted(path: String): String = EXECROOT.resolve(path).toString()
