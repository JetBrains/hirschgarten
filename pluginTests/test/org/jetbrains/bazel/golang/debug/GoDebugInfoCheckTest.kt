package org.jetbrains.bazel.golang.debug

import com.google.devtools.intellij.ideinfo.IntellijIdeInfo.ActionInfo
import com.google.devtools.intellij.ideinfo.IntellijIdeInfo.CompilationMode
import com.google.devtools.intellij.ideinfo.IntellijIdeInfo.GoDebugInfo
import com.google.devtools.intellij.ideinfo.IntellijIdeInfo.TargetIdeInfo
import com.google.devtools.intellij.ideinfo.IntellijIdeInfo.TargetKey
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.bazel.label.Label
import org.junit.jupiter.api.Test

private val MAIN = Label.parse("@@//:main")
private val LIB = Label.parse("@@//lib:lib")

private const val BUILDER = "bazel-out/darwin_arm64-opt-exec/bin/external/rules_go++go_sdk+go_default_sdk/builder_reset/builder"

private const val DBG_GO_COMPILE_FLAGS = "-N -l -shared"

class GoDebugInfoCheckTest {
  @Test
  fun `compile has debug info with -N and -l`() {
    assertThat(compileAction(DBG_GO_COMPILE_FLAGS).hasGoCompileDebugInfo()).isTrue()
    assertThat(compileAction("-shared").hasGoCompileDebugInfo()).isFalse()
    assertThat(compileAction("-N -shared").hasGoCompileDebugInfo()).isFalse()
    assertThat(compileAction("-l -shared").hasGoCompileDebugInfo()).isFalse()
    assertThat(compileAction("-dwarf=false -N -l -shared").hasGoCompileDebugInfo()).isFalse()
  }

  @Test
  fun `compile without Go compile flags has no debug info`() {
    assertThat(action("GoCompilePkg", "-src", "main.go").hasGoCompileDebugInfo()).isFalse()

    // a truncated command line must not fail the check
    assertThat(action("GoCompilePkg", "-gcflags").hasGoCompileDebugInfo()).isFalse()
  }

  @Test
  fun `link has debug info without -s and -w`() {
    assertThat(linkAction().hasGoLinkDebugInfo()).isTrue()
    assertThat(linkAction("-s", "-w").hasGoLinkDebugInfo()).isFalse()
    assertThat(linkAction("-w").hasGoLinkDebugInfo()).isFalse()
    assertThat(linkAction("-s").hasGoLinkDebugInfo()).isFalse()
    assertThat(linkAction("-s", "-w=false").hasGoLinkDebugInfo()).isTrue()
    assertThat(linkAction("-w", "-w=false").hasGoLinkDebugInfo()).isTrue()
    assertThat(linkAction("-s=false").hasGoLinkDebugInfo()).isTrue()
  }

  @Test
  fun `dbg build has no issues`() {
    val result = GoDebugInfoCheck.check(
      listOf(
        target(MAIN, compile = listOf(compileAction(DBG_GO_COMPILE_FLAGS)), link = listOf(linkAction()), mode = CompilationMode.DBG),
        target(LIB, compile = listOf(compileAction(DBG_GO_COMPILE_FLAGS)), mode = CompilationMode.DBG),
      ),
    )

    assertThat(result.issues).isEmpty()
  }

  @Test
  fun `fastbuild build reports compile and link issues`() {
    val result = GoDebugInfoCheck.check(
      listOf(
        target(MAIN, compile = listOf(compileAction("-shared")), link = listOf(linkAction("-s", "-w"))),
        target(LIB, compile = listOf(compileAction("-shared"))),
      ),
    )

    assertThat(result.issues.map { it.label to it.action.mnemonic }).containsExactly(
      MAIN to "GoCompilePkg",
      MAIN to "GoLink",
      LIB to "GoCompilePkg",
    )
    assertThat(result.issues.first().toString()).isEqualTo("$MAIN (GoCompilePkg, fastbuild): $BUILDER compilepkg -gcflags -shared")
  }

  @Test
  fun `stripped dbg build reports a link issue`() {
    val result = GoDebugInfoCheck.check(
      listOf(target(MAIN, compile = listOf(compileAction(DBG_GO_COMPILE_FLAGS)), link = listOf(linkAction("-s", "-w")), mode = CompilationMode.DBG)),
    )
    assertThat(result.issues.map { it.action.mnemonic to it.compilationMode }).containsExactly("GoLink" to CompilationMode.DBG)
  }

  @Test
  fun `non-go targets without go debug info have no issues`() {
    val result = GoDebugInfoCheck.check(listOf(TargetIdeInfo.newBuilder().setKey(TargetKey.newBuilder().setLabel(LIB.toString())).build()))
    assertThat(result.issues).isEmpty()
  }
}

private fun compileAction(goCompileFlags: String): ActionInfo {
  return action("GoCompilePkg", "compilepkg", "-gcflags", goCompileFlags)
}

private fun linkAction(vararg linkerFlags: String): ActionInfo {
  // rules_go passes the flags of the Go linker after the flags of the builder
  return action("GoLink", "link", "-o", "bazel-out/darwin_arm64-dbg/bin/main_/main", "--", *linkerFlags, "-linkmode", "external")
}

private fun action(mnemonic: String, vararg arguments: String): ActionInfo {
  return ActionInfo.newBuilder()
    .setMnemonic(mnemonic)
    .addArguments(BUILDER)
    .addAllArguments(arguments.asList())
    .build()
}

private fun target(
  label: Label,
  compile: List<ActionInfo> = emptyList(),
  link: List<ActionInfo> = emptyList(),
  mode: CompilationMode = CompilationMode.FASTBUILD,
): TargetIdeInfo {
  return TargetIdeInfo.newBuilder()
    .setKey(TargetKey.newBuilder().setLabel(label.toString()))
    .setGoDebugInfo(
      GoDebugInfo.newBuilder()
        .addAllCompileActions(compile)
        .addAllLinkActions(link)
        .setCompilationMode(mode),
    )
    .build()
}
