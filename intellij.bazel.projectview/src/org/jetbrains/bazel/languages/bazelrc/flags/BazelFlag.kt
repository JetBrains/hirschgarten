package org.jetbrains.bazel.languages.bazelrc.flags

import org.jetbrains.annotations.ApiStatus
import java.lang.reflect.Field
import kotlin.reflect.KProperty

@ApiStatus.Internal
sealed class Flag {
  abstract val name: String

  data class Unknown(override val name: String) : Flag()

  data class Void(override val name: String) : Flag()

  data class Boolean(override val name: String) : Flag() {
    /**
     * Returns the value that the command-line [argument] sets for this flag, or `null` when [argument] does not set this flag.
     *
     * The [argument] can be `--name`, `--noname` or `--name=value`, with the name or the old name of the flag.
     * The value has the forms that the `BooleanConverter` of Bazel accepts, with no case sensitivity.
     */
    fun valueOf(argument: String): kotlin.Boolean? {
      for (flagName in option.flagNames()) {
        when {
          argument == "--$flagName" -> return true
          argument == "--no$flagName" -> return false
          argument.startsWith("--$flagName=") -> return when (argument.substringAfter('=').lowercase()) {
            in ENABLED_VALUES -> true
            in DISABLED_VALUES -> false
            else -> null
          }
        }
      }
      return null
    }

    /** Returns the value that the last of the command-line [arguments] sets for this flag, or `null` when no argument sets it. */
    fun lastValueIn(arguments: List<String>): kotlin.Boolean? = arguments.asReversed().firstNotNullOfOrNull(::valueOf)

    private companion object {
      val ENABLED_VALUES = setOf("true", "1", "yes", "t", "y")
      val DISABLED_VALUES = setOf("false", "0", "no", "f", "n")
    }
  }

  data class TriState(override val name: String) : Flag()

  data class Integer(override val name: String) : Flag()

  data class Path(override val name: String) : Flag()

  data class Double(override val name: String) : Flag()

  data class Duration(override val name: String) : Flag()

  data class Str(override val name: String) : Flag()

  data class Label(override val name: String) : Flag()

  data class OneOf(override val name: String) : Flag()

  /** Lazily load and return the @Option() annotation associated with this value, if any. */
  val option: Option by object : LazyExtension<Option, Flag>() {
    override fun initValue(o: Flag): Option =
      KnownFlags.declaredFieldsMap[o.name]?.getDeclaredAnnotation(Option::class.java) ?: Option(o.name)
  }

  companion object {
    internal val KnownFlags.declaredFieldsMap by object : LazyExtension<Map<String, Field>, KnownFlags>() {
      override fun initValue(o: KnownFlags): Map<String, Field> =
        KnownFlags::class.java.declaredFields
          .filter { it.getDeclaredAnnotation(Option::class.java) != null }
          .associateBy { it.name }
    }

    private val KnownFlags.allFlags by object : LazyExtension<Map<String, Flag>, KnownFlags>() {
      override fun initValue(o: KnownFlags): Map<String, Flag> =
        KnownFlags.declaredFieldsMap
          .values
          .mapNotNull {
            it.getDeclaredAnnotation(Option::class.java)?.let { op -> Pair(it, op) }
          }.mapNotNull { (f, op) -> (f.get(o) as? Flag)?.let { flag -> Pair(flag, op) } }
          .flatMap { knownFlagNames(it) }
          .toMap()
    }

    private val KnownFlags.allCommands by object : LazyExtension<Set<String>, KnownFlags>() {
      override fun initValue(o: KnownFlags): Set<String> =
        KnownFlags.allFlags
          .flatMap { x ->
            x.value.option.commands
              .asIterable()
          }.toSet()
    }

    fun commands() = KnownFlags.allCommands

    fun byName(name: String) = KnownFlags.allFlags[name]

    fun all() = KnownFlags.allFlags
  }
}

internal fun knownFlagNames(pair: Pair<Flag, Option>): List<Pair<String, Flag>> {
  val (flag, option) = pair
  val names = option.flagNames()
  val arguments =
    when (flag) {
      is Flag.Boolean -> names.flatMap { listOf("--$it", "--no$it") }
      is Flag.TriState -> names.flatMap { listOf("--$it", "--no$it") }
      else -> names.map { "--$it" }
    }

  return arguments.map { it to flag }
}

/** Returns the name and the old name of the flag, without the `--` prefix. The list has no old name when the flag has none. */
private fun Option.flagNames(): List<String> = listOf(name, oldName).filter { it.isNotEmpty() }

internal abstract class LazyExtension<T, This> {
  private lateinit var value: T & Any

  operator fun getValue(o: This, p: KProperty<*>): T {
    if (!::value.isInitialized) {
      value = initValue(o)
    }
    return value
  }

  abstract fun initValue(o: This): T & Any
}
