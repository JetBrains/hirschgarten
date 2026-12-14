package org.jetbrains.bazel.test.framework.testproject

import org.jetbrains.bazel.commons.TargetKind
import org.jetbrains.bazel.label.DependencyLabel
import org.jetbrains.bazel.label.DependencyLabelKind
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.sync.workspace.snapshot.OutputLocationCollectionBuilder
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceAspectIds
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceConfigurationId
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import org.jetbrains.bazel.test.framework.target.TestBuildTarget
import org.jetbrains.bazel.workspace.model.test.framework.TEST_OUTPUT_ROOT
import org.jetbrains.bsp.protocol.BuildTarget
import org.jetbrains.bsp.protocol.BuildTargetData
import org.jetbrains.bsp.protocol.OutputLocation
import org.jetbrains.bsp.protocol.OutputLocationCollection

class TestTargetBuilder internal constructor(private val label: Label, private val kind: TargetKind) {
  private val sources = mutableListOf<OutputLocation>()
  private val resources = mutableListOf<OutputLocation>()
  private val dependencies = mutableListOf<DependencyLabel>()
  private val data = mutableListOf<BuildTargetData>()
  private val tags = mutableListOf<String>()
  private var configuration = WorkspaceConfigurationId.EMPTY
  private var aspectIds = WorkspaceAspectIds.EMPTY

  fun srcs(vararg paths: String, generated: Boolean = false) {
    sources += locations(paths, generated)
  }

  fun sourceLocations(vararg locations: OutputLocation) {
    sources += locations
  }

  fun resources(vararg paths: String, generated: Boolean = false) {
    resources += locations(paths, generated)
  }

  fun deps(vararg labels: String) {
    dependencies += labels.map { DependencyLabel(targetKey = WorkspaceTargetKey(label = Label.parse(it))) }
  }

  fun exports(vararg labels: String) {
    dependencies += labels.map {
      DependencyLabel(targetKey = WorkspaceTargetKey(label = Label.parse(it)), kind = DependencyLabelKind.EXPORT_ONLY)
    }
  }

  fun tags(vararg tags: String) {
    this.tags += tags
  }

  fun configuration(configuration: WorkspaceConfigurationId) {
    this.configuration = configuration
  }

  /** Marks the target as a target that an aspect created. */
  fun aspectIds(vararg ids: String) {
    this.aspectIds = WorkspaceAspectIds.of(ids.toList())
  }

  fun data(vararg items: BuildTargetData) {
    for (item in items) {
      val index = data.indexOfFirst { it::class == item::class }
      if (index < 0) {
        data += item
      }
      else {
        data[index] = item
      }
    }
  }

  internal fun build(): BuildTarget =
    TestBuildTarget(
      key = WorkspaceTargetKey(label = label, configuration = configuration, aspectIds = aspectIds),
      dependencies = dependencies.toList(),
      kind = kind,
      sources = OutputLocationCollectionBuilder.ofLocations(sources),
      resources = OutputLocationCollectionBuilder.ofLocations(resources),
      data = data.toList(),
      tags = tags.toList(),
    )
}

private fun locations(paths: Array<out String>, generated: Boolean): List<OutputLocation> =
  paths.map { if (generated) OutputLocation.Output(TEST_OUTPUT_ROOT, it) else OutputLocation.Workspace(it) }

fun buildTarget(label: Label, kind: TargetKind, declare: TestTargetBuilder.() -> Unit = {}): BuildTarget =
  TestTargetBuilder(label, kind).apply(declare).build()

fun buildTarget(label: String, kind: TargetKind, declare: TestTargetBuilder.() -> Unit = {}): BuildTarget =
  buildTarget(Label.parse(label), kind, declare)

fun workspaceLocations(vararg relativePaths: String): OutputLocationCollection =
  OutputLocationCollectionBuilder.ofLocations(relativePaths.map(OutputLocation::Workspace))
