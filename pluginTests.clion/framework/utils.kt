package org.jetbrains.bazel

import com.intellij.util.system.OS
import com.jetbrains.cidr.lang.toolchains.CidrCompilerSwitches
import com.jetbrains.cidr.lang.workspace.OCCompilerSettings
import com.jetbrains.cidr.lang.workspace.compiler.OCCompilerId

fun OCCompilerSettings.lookupCompilerSwitch(flag: String): List<String> {
  val switches = getCompilerSwitches() ?: return emptyList()

  return switches.getList(CidrCompilerSwitches.Format.BASH_SHELL)
    .map { it.trimStart('-') }
    .filter { it.startsWith(flag) }
    .map { it.substring(flag.length).trimStart('=') }
}

fun OCCompilerSettings.resolveCompilerSwitches(): List<String> {
  return compilerSwitches?.getList(CidrCompilerSwitches.Format.BASH_SHELL).orEmpty()
}

/** OS helper to avoid conflicts when importing OS from JUnit. */
fun isWindows(): Boolean = OS.CURRENT == OS.Windows

fun isLinux(): Boolean = OS.CURRENT == OS.Linux

fun isMacOS(): Boolean = OS.CURRENT == OS.macOS

/** The compiler of the C++ toolchain that Bazel configures from the host, on the current OS. */
fun platformDefaultCompiler(): OCCompilerId = when (OS.CURRENT) {
  OS.Linux -> OCCompilerId.GCC
  OS.macOS -> OCCompilerId.APPLE_CLANG
  OS.Windows -> OCCompilerId.MSVC
  OS.FreeBSD, OS.OHOS, OS.Other -> error("No default compiler is known for ${OS.CURRENT}")
}

/** The Clang compiler of the current OS, for a project that selects Clang as its compiler. On macOS, this is Apple Clang. */
fun platformClangCompiler(): OCCompilerId = when (OS.CURRENT) {
  OS.Linux -> OCCompilerId.CLANG
  OS.macOS -> OCCompilerId.APPLE_CLANG
  OS.Windows, OS.FreeBSD, OS.OHOS, OS.Other -> error("No Clang compiler is known for ${OS.CURRENT}")
}
