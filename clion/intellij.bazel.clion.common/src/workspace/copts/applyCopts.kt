package org.jetbrains.bazel.clion.workspace.copts

import com.jetbrains.cidr.lang.toolchains.CidrSwitchBuilder
import com.jetbrains.cidr.lang.workspace.compiler.CompilerSpecificSwitchBuilder
import com.jetbrains.cidr.lang.workspace.compiler.OCCompilerId
import com.jetbrains.cidr.lang.workspace.compiler.OCCompilerKind
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.clion.workspace.CcImportContext
import org.jetbrains.bazel.clion.workspace.copts.CoptsPath.INCLUDE
import org.jetbrains.bazel.clion.workspace.copts.CoptsPath.QUOTE_INCLUDE
import org.jetbrains.bazel.clion.workspace.copts.CoptsPath.SYSTEM_INCLUDE
import org.jetbrains.bazel.clion.workspace.copts.CoptsPath.SYSROOT
import org.jetbrains.bazel.clion.workspace.resolveExecutionRootPath

private val GNU_COMPILERS = setOf(OCCompilerId.GCC, OCCompilerId.CLANG, OCCompilerId.APPLE_CLANG)

private val GNU_PROCESSORS = listOf(
  GnuPathProcessor("-I", INCLUDE),
  GnuPathProcessor("-isystem", SYSTEM_INCLUDE),
  GnuPathProcessor("-iquote", QUOTE_INCLUDE),
  GnuPathProcessor("--sysroot", SYSROOT, operandPrefix = "="),
  HeaderSysrootProcessor(),
  OperandProcessor("-include-pch"),
  OperandProcessor("-include-pth"),
  OperandProcessor("-imacros"),
  ImplicitIncludeProcessor("-include"),
  ImplicitIncludeProcessor("--include", separator = "="),
)

private val MSVC_PROCESSORS = listOf(
  MsvcPathProcessor("/I", INCLUDE),
  MsvcPathProcessor("-I", INCLUDE),
  MsvcPathProcessor("/external:I", SYSTEM_INCLUDE),
  MsvcPathProcessor("-external:I", SYSTEM_INCLUDE),
  ImplicitIncludeProcessor("/FI"),
  ImplicitIncludeProcessor("-FI"),
)

private val CLANG_CL_PROCESSORS = MSVC_PROCESSORS + listOf(
  GnuPathProcessor("/clang:-I", INCLUDE, operandPrefix = "/clang:"),
  GnuPathProcessor("/clang:-iquote", QUOTE_INCLUDE, operandPrefix = "/clang:"),
  GnuPathProcessor("/clang:-isystem", SYSTEM_INCLUDE, operandPrefix = "/clang:"),
)

/** Clang gives the options of `-Xclang` to its preprocessor, GCC does not. */
private fun gnuForwarders(xclangReachesPreprocessor: Boolean): List<CoptsForwarder> = listOf(
  CoptsForwardNext("-Xclang", reachesPreprocessor = xclangReachesPreprocessor),
  CoptsForwardNext("-Xclangas"),
  CoptsForwardNext("-Xanalyzer"),
  CoptsForwardNext("-Xpreprocessor", reachesPreprocessor = true),
  CoptsForwardNext("-Xassembler"),
  CoptsForwardNext("-Xlinker"),
  CoptsForwardNext("-mllvm"),
  CoptsForwardNext("-Xarch_", prefix = true),
  CoptsForwardNext("-Xopenmp-target", prefix = true),
  CoptsForwardCommaSeparated("-Wp", reachesPreprocessor = true),
  CoptsForwardCommaSeparated("-Wa"),
  CoptsForwardCommaSeparated("-Wl"),
)

private val CLANG_CL_FORWARDERS = listOf(
  CoptsForwardNext("-Xclang", reachesPreprocessor = true),
  CoptsForwardJoined("/clang:", reachesPreprocessor = true),
)

private class CoptsSyntax(val processors: List<CoptsProcessor>, val forwarders: List<CoptsForwarder> = emptyList())

private val GCC_SYNTAX = CoptsSyntax(GNU_PROCESSORS, gnuForwarders(xclangReachesPreprocessor = false))
private val CLANG_SYNTAX = CoptsSyntax(GNU_PROCESSORS, gnuForwarders(xclangReachesPreprocessor = true))
private val MSVC_SYNTAX = CoptsSyntax(MSVC_PROCESSORS)
private val CLANG_CL_SYNTAX = CoptsSyntax(CLANG_CL_PROCESSORS, CLANG_CL_FORWARDERS)
private val UNKNOWN_SYNTAX = CoptsSyntax(emptyList())

private class CoptsProcessorStream(private val sink: CoptsSink, private val processors: List<CoptsProcessor>) {
  private var pending: CoptsProcessor? = null

  fun accepts(option: String): Boolean = pending != null || processorFor(option) != null

  private fun processorFor(option: String): CoptsProcessor? = processors.firstOrNull { it.matches(option) }

  fun consume(option: String) {
    // Bazel writes an empty option when a make variable expands to nothing.
    if (option.isBlank()) {
      if (pending?.dropsFlagOnBlankOperand == true) pending = null
      return
    }

    pending?.let {
      pending = null
      it.apply(sink, option, option)
      return
    }

    val processor = processorFor(option)
    if (processor == null) {
      sink.withSwitch(option)
    } else if (option == processor.flag) {
      processor.applyFlag(sink)
      pending = processor
    } else {
      processor.apply(sink, option, processor.joinedValue(option))
    }
  }
}

internal fun CoptsSink.applyCopts(kind: OCCompilerKind, options: List<String>) {
  val syntax = when (kind.id) {
    OCCompilerId.GCC -> GCC_SYNTAX
    OCCompilerId.CLANG, OCCompilerId.APPLE_CLANG -> CLANG_SYNTAX
    OCCompilerId.MSVC -> MSVC_SYNTAX
    OCCompilerId.CLANG_CL -> CLANG_CL_SYNTAX
    else -> UNKNOWN_SYNTAX
  }
  val stream = CoptsProcessorStream(this, syntax.processors)
  val forwardStreams = mutableMapOf<String, CoptsProcessorStream?>()
  val iterator = options.iterator()
  options@ while (iterator.hasNext()) {
    val option = iterator.next()
    if (!stream.accepts(option)) {
      for (forwarder in syntax.forwarders) {
        val flag = forwarder.match(option) ?: continue
        val values = forwarder.expand(option, iterator)
        val forwarded = if (flag in forwardStreams) {
          forwardStreams[flag]
        } else {
          forward(forwarder, flag)?.let { CoptsProcessorStream(it, GNU_PROCESSORS) }.also { forwardStreams[flag] = it }
        }
        if (forwarded != null) {
          values.forEach { forwarded.consume(it) }
        } else if (values.isEmpty()) {
          withSwitch(option)
        } else {
          forwarder.apply(this, flag, values)
        }
        continue@options
      }
    }
    stream.consume(option)
  }
}

@ApiStatus.Internal
context(ctx: CcImportContext)
fun CompilerSpecificSwitchBuilder.applyCopts(kind: OCCompilerKind, options: List<String>) {
  val sink = SwitchBuilderSink(this, kind, ctx)
  sink.applyCopts(kind, options)
  sink.flushForwardedOptions()
}

private class SwitchBuilderSink(
  private val builder: CompilerSpecificSwitchBuilder,
  private val kind: OCCompilerKind,
  private val ctx: CcImportContext,
) : CoptsSink {
  private val forwardedOptions = mutableListOf<() -> Unit>()

  override fun withSwitch(switch: String) {
    if (switch.isNotBlank()) builder.withSwitch(switch)
  }

  override fun withPath(option: CoptsPath, path: String, executionRootRelative: Boolean) {
    val resolved = if (executionRootRelative) ctx.resolveExecutionRootPath(path)?.toString() ?: path else path
    when (option) {
      INCLUDE -> builder.withIncludePath(resolved)
      SYSTEM_INCLUDE -> builder.withSystemIncludePath(resolved)
      QUOTE_INCLUDE -> builder.withQuoteIncludePath(resolved)
      SYSROOT -> builder.withSysroot(resolved)
    }
  }

  override fun forward(forwarder: CoptsForwarder, flag: String): CoptsSink? {
    // The switch builder of clang-cl writes paths in the MSVC spelling, which the forwarded options cannot use.
    if (kind.id !in GNU_COMPILERS) return null
    val forwardedBuilder = kind.getSwitchBuilder(CidrSwitchBuilder())
    forwardedOptions.add { forwarder.apply(this, flag, forwardedBuilder.buildRaw()) }
    return SwitchBuilderSink(forwardedBuilder, kind, ctx)
  }

  fun flushForwardedOptions() {
    forwardedOptions.forEach { it() }
  }
}
