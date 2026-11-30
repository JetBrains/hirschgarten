package org.jetbrains.bazel.tests.performance

import com.intellij.diagnostic.rethrowControlFlowException
import com.intellij.ide.starter.ci.CIServer
import com.intellij.ide.starter.extended.metrics.shared.getEventsFromFUSByGroup
import com.intellij.ide.starter.runner.IDERunContext
import com.intellij.platform.testFramework.teamCity.TeamCityReporter
import com.intellij.tools.ide.metrics.collector.metrics.PerformanceMetrics
import com.intellij.tools.ide.metrics.collector.starter.collector.StarterMetricsCollector
import com.jetbrains.fus.reporting.model.lion3.LogEvent

private const val GROUP_ID = "bazel.sync"
private const val METRIC_PREFIX = "fus_bazel.sync"

/** A language value such as `c/c++` has characters that do not belong in a metric name. */
private val NOT_METRIC_NAME_CHAR = Regex("[^a-z0-9_.+-]")

/**
 * Converts the `bazel.sync` FUS events of a test run to IJ Perf metrics.
 *
 * The metrics of one sync start with `fus_bazel.sync.<sync phase>`, for example `fus_bazel.sync.first_phase`.
 * The durations are the whole sync, each sync phase (`.phase.<phase>`) and each workspace importer (`.importer.<class>`).
 * The counters are the resolved targets (`.resolved.targets`) and the targets of each language (`.targets.<language>`).
 * FUS rounds the target counts.
 * The metrics of two syncs of the same sync phase are added up.
 *
 * The run must record the events with a test scheme from the code: the server scheme does not know all events of the group.
 */
internal class BazelSyncFUSMetricsCollector : StarterMetricsCollector {
  override fun collect(runContext: IDERunContext): List<PerformanceMetrics.Metric> {
    val metrics = try {
      collectBazelSyncMetrics(runContext.testContext.getEventsFromFUSByGroup(GROUP_ID))
    }
    catch (e: Throwable) {
      rethrowControlFlowException(e)
      reportFailure(e.message.orEmpty(), e.stackTraceToString())
      return emptyList()
    }
    if (metrics.isEmpty()) {
      reportFailure("No Bazel sync in the FUS events of group '$GROUP_ID'", "")
    }
    return metrics
  }

  private fun reportFailure(message: String, details: String) {
    CIServer.instance.reportTestFailure(
      testName = "Collection of the Bazel sync FUS metrics failed",
      message = message,
      details = details,
      kind = TeamCityReporter.SyntheticTestKind.SOFT_ASSERT_FAILURE,
    )
  }
}

private fun collectBazelSyncMetrics(events: List<LogEvent>): List<PerformanceMetrics.Metric> {
  val durations = LinkedHashMap<String, Int>()
  val counters = LinkedHashMap<String, Int>()

  val eventsBySync = events.groupBy { it.number("ide_activity_id") }
  for ((activityId, syncEvents) in eventsBySync) {
    if (activityId == null) continue
    val started = syncEvents.firstOrNull { it.event.id == "sync.started" } ?: continue
    val syncPhase = started.string("sync_phase")?.lowercase() ?: continue
    val prefix = "$METRIC_PREFIX.$syncPhase"

    for (event in syncEvents) {
      when (event.event.id) {
        "sync.finished" -> {
          durations.add(prefix, event.number("duration_ms"))
          counters.add("$prefix.resolved.targets", event.number("resolved_target_count"))
        }
        "phase.finished" -> {
          val phase = event.string("phase")?.lowercase() ?: continue
          durations.add("$prefix.phase.$phase", event.number("duration_ms"))
        }
        "workspace.importer.finished" -> {
          val importer = event.string("importer")?.substringAfterLast('.') ?: continue
          durations.add("$prefix.importer.$importer", event.number("duration_ms"))
        }
        "language.discovered" -> {
          val language = event.string("language")?.lowercase()?.replace(NOT_METRIC_NAME_CHAR, "_") ?: continue
          counters.add("$prefix.targets.$language", event.number("target_count"))
        }
      }
    }
  }

  return durations.map { (name, value) -> PerformanceMetrics.newDuration(name, value) } +
         counters.map { (name, value) -> PerformanceMetrics.newCounter(name, value) }
}

private fun MutableMap<String, Int>.add(name: String, value: Long?) {
  if (value != null) merge(name, value.toInt(), Int::plus)
}

private fun LogEvent.number(key: String): Long? = (event.data[key] as? Number)?.toLong()

private fun LogEvent.string(key: String): String? = event.data[key] as? String
