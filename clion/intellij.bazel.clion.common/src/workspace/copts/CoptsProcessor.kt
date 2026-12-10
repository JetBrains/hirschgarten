package org.jetbrains.bazel.clion.workspace.copts

internal interface CoptsSink {
  fun withSwitch(switch: String) {}

  /** Adds the [path] of [option]. A path that is not [executionRootRelative] keeps its spelling. */
  fun withPath(option: CoptsPath, path: String, executionRootRelative: Boolean) {}

  fun withImplicitInclude(file: String) {}

  fun withHeaderSysroot(path: String) {}

  /**
   * Returns the sink for the options that [forwarder] passes on with [flag], for example `-Xclang`.
   * Returns null to keep the forwarded options in place as switches.
   */
  fun forward(forwarder: CoptsForwarder, flag: String): CoptsSink?
}

internal enum class CoptsPath { INCLUDE, SYSTEM_INCLUDE, QUOTE_INCLUDE, SYSROOT }

/** A compile option with an operand, joined to [flag] after the separator or in the next option. */
internal abstract class CoptsProcessor(val flag: String, separator: String = "") {
  private val joinedPrefix = flag + separator

  /** True when a blank operand drops the flag. Otherwise, the flag waits for the next option that is not blank. */
  abstract val dropsFlagOnBlankOperand: Boolean

  fun matches(option: String): Boolean = option == flag || option.startsWith(joinedPrefix)

  fun joinedValue(option: String): String = option.removePrefix(joinedPrefix)

  /** Applies the [flag] that has its operand in the next option. */
  open fun applyFlag(sink: CoptsSink) {}

  /** Applies [option], which is the operand or the option with the joined operand, with its [value]. */
  abstract fun apply(sink: CoptsSink, option: String, value: String)
}

/** The GNU spelling of a path option. */
internal class GnuPathProcessor(
  flag: String,
  private val path: CoptsPath,
  private val operandPrefix: String = "",
) : CoptsProcessor(flag) {
  override val dropsFlagOnBlankOperand: Boolean get() = true

  override fun apply(sink: CoptsSink, option: String, value: String) {
    val operand = value.removePrefix(operandPrefix)
    // GCC and Clang replace a `=` prefix of an include path with the sysroot.
    sink.withPath(path, operand, executionRootRelative = !operand.startsWith("="))
  }
}

/** The MSVC spelling of a path option. */
internal class MsvcPathProcessor(flag: String, private val path: CoptsPath) : CoptsProcessor(flag) {
  override val dropsFlagOnBlankOperand: Boolean get() = true

  override fun apply(sink: CoptsSink, option: String, value: String) {
    sink.withPath(path, value, executionRootRelative = true)
  }
}

/** An option that keeps its spelling. It takes the operand, so that the operand is not read as an option. */
internal open class OperandProcessor(flag: String, separator: String = "") : CoptsProcessor(flag, separator) {
  override val dropsFlagOnBlankOperand: Boolean get() = false

  override fun applyFlag(sink: CoptsSink) {
    sink.withSwitch(flag)
  }

  override fun apply(sink: CoptsSink, option: String, value: String) {
    sink.withSwitch(option)
  }
}

internal class ImplicitIncludeProcessor(flag: String, separator: String = "") : OperandProcessor(flag, separator) {
  override fun apply(sink: CoptsSink, option: String, value: String) {
    super.apply(sink, option, value)
    if (value.isNotBlank()) sink.withImplicitInclude(value)
  }
}

internal class HeaderSysrootProcessor : OperandProcessor("-isysroot") {
  override fun apply(sink: CoptsSink, option: String, value: String) {
    super.apply(sink, option, value)
    if (value.isNotBlank()) sink.withHeaderSysroot(value)
  }
}
