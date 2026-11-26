package org.jetbrains.bazel.test.framework

/** Matches a sync diagnostic that a test expects. [assertLastSyncSucceeded] ignores a diagnostic that it matches. */
typealias ExpectedWarning = (diagnostic: String) -> Boolean

@DslMarker
annotation class ExpectedWarningsDsl

/**
 * Makes the list of the expected warnings. Each [ExpectedWarningsBuilder.expect] block describes one warning:
 *
 * ```
 * expectedWarnings {
 *   expect {
 *     startsWith("Traceback (most recent call last):")
 *     contains("Error in fail:")
 *   }
 * }
 * ```
 */
fun expectedWarnings(configure: ExpectedWarningsBuilder.() -> Unit): List<ExpectedWarning> =
  ExpectedWarningsBuilder().apply(configure).build()

@ExpectedWarningsDsl
class ExpectedWarningsBuilder internal constructor() {
  private val warnings = mutableListOf<ExpectedWarning>()

  /** Expects a warning that matches all the conditions of [configure]. [configure] must add at least one condition. */
  fun expect(configure: ExpectedWarningBuilder.() -> Unit) {
    warnings.add(ExpectedWarningBuilder().apply(configure).build())
  }

  internal fun build(): List<ExpectedWarning> = warnings.toList()
}

@ExpectedWarningsDsl
class ExpectedWarningBuilder internal constructor() {
  private val conditions = mutableListOf<ExpectedWarning>()

  fun matches(condition: ExpectedWarning) {
    conditions.add(condition)
  }

  fun equalTo(text: String): Unit = matches { it == text }

  fun startsWith(prefix: String): Unit = matches { it.startsWith(prefix) }

  fun contains(text: String): Unit = matches { it.contains(text) }

  internal fun build(): ExpectedWarning {
    require(conditions.isNotEmpty()) { "An expected warning needs at least one condition" }
    val conditions = conditions.toList()
    return { diagnostic -> conditions.all { it(diagnostic) } }
  }
}
