package org.jetbrains.bazel.sync.workspace.mapper

import com.google.devtools.build.lib.query2.proto.proto2api.Build
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.commons.BazelPathsResolver
import org.jetbrains.bazel.commons.LanguageClass
import org.jetbrains.bazel.commons.TargetKind
import org.jetbrains.bazel.commons.phased.generatorName
import org.jetbrains.bazel.commons.phased.interestingDeps
import org.jetbrains.bazel.commons.phased.isExecutable
import org.jetbrains.bazel.commons.phased.isManual
import org.jetbrains.bazel.commons.phased.isNoIde
import org.jetbrains.bazel.commons.phased.isTestOnly
import org.jetbrains.bazel.commons.phased.kind
import org.jetbrains.bazel.commons.phased.name
import org.jetbrains.bazel.commons.phased.resources
import org.jetbrains.bazel.commons.phased.srcs
import org.jetbrains.bazel.commons.phased.tags
import org.jetbrains.bazel.label.DependencyLabel
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.label.assumeResolved
import org.jetbrains.bazel.languages.projectview.ProjectView
import org.jetbrains.bazel.languages.projectview.allowManualTargetsSync
import org.jetbrains.bazel.sync.workspace.snapshot.OutputLocationCollectionBuilder
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import org.jetbrains.bazel.sync.workspace.targetKind.TargetKindService
import org.jetbrains.bsp.protocol.BuildTarget
import org.jetbrains.bsp.protocol.BuildTargetInfo
import org.jetbrains.bsp.protocol.OutputLocation
import kotlin.io.path.exists
import kotlin.io.path.isRegularFile

@ApiStatus.Internal
class PhasedBazelProjectMapper(
  private val bazelPathsResolver: BazelPathsResolver,
  private val projectView: ProjectView,
) {
  fun mapTargets(
    targets: Map<Label, Build.Target>
  ): List<BuildTarget> =
    targets.values
      .asSequence()
      .filter { it.isSupported() && it.isSynced() }
      .map { it.toBspBuildTarget(targets) }
      .toList()

  /**
   * The labels of all [targets] that the sync covers.
   * [mapTargets] maps only the targets whose kind it supports, so it leaves out a target such as an `alias`.
   */
  fun syncedTargetLabels(targets: Map<Label, Build.Target>): List<Label> =
    targets.filterValues { it.isSynced() }.keys.toList()

  private fun Build.Target.isSynced(): Boolean = (projectView.allowManualTargetsSync || !isManual) && !isNoIde

  private fun Build.Target.toBspBuildTarget(targets: Map<Label, Build.Target>): BuildTarget {
    val label = Label.parse(name).assumeResolved()
    return BuildTarget(
      info = BuildTargetInfo(
        key = WorkspaceTargetKey(label = label),
        kind = inferKind(),
        generatorName = generatorName,
        isTestOnly = isTestOnly,
        tags = tags,
        workspaceName = "_main",
      ),
      dependencies = interestingDeps.map { DependencyLabel.parse(it) },
      sources = OutputLocationCollectionBuilder.ofLocations(calculateSources(targets)),
      resources = OutputLocationCollectionBuilder.ofLocations(calculateResources(targets)),
      data = emptyList(),
    )
  }

  private fun Build.Target.inferKind(): TargetKind {
    val inferredRuleKind = TargetKindService.getInstance().guessFromRuleName(kind, isExecutable)
    if (inferredRuleKind.languageClasses.isNotEmpty()) return inferredRuleKind
    return inferredRuleKind.copy(languageClasses = languagesFromSources().toSet())
  }

  private fun Build.Target.languagesFromSources(): Sequence<LanguageClass> = srcs.asSequence().mapNotNull {
    LanguageClass.fromExtension(it.substringAfterLast('.'))
  }

  /**
   * Keeps a target in the first-phase snapshot only when its kind is a predefined rule or its sources have a known language.
   * A target of another kind, such as a `filegroup`, an `alias` or a copy rule, gives no module in the first phase.
   * Such targets are most of a large query result, so this filter keeps the first phase fast.
   * In ultimate, the query finds about 79,000 synced targets, and this filter keeps about 16,000 of them.
   * The aspect phase still gets all synced targets through [syncedTargetLabels].
   */
  private fun Build.Target.isSupported(): Boolean {
    return TargetKindService.getInstance().findPredefinedRule(kind) != null ||
           languagesFromSources().any()
  }

  private fun Build.Target.calculateSources(targets: Map<Label, Build.Target>): List<OutputLocation> {
    val sourceFiles = srcs.calculateFiles()
    val itemsFromDependencies = srcs.calculateModuleDependencies(targets).flatMap { it.calculateSources(targets) }
    return (sourceFiles + itemsFromDependencies).distinct()
  }

  private fun Build.Target.calculateResources(targets: Map<Label, Build.Target>): List<OutputLocation> {
    val directResources = resources.calculateFiles()
    val resourcesFromDependencies = resources.calculateModuleDependencies(targets).flatMap { it.calculateResources(targets) }
    return (directResources + resourcesFromDependencies).distinct()
  }

  private fun List<String>.calculateModuleDependencies(targets: Map<Label, Build.Target>): List<Build.Target> =
    mapNotNull { Label.parseOrNull(it) }
      .mapNotNull { targets[it] }

  private fun List<String>.calculateFiles(): List<OutputLocation> =
    map { it.bazelFileFormatToWorkspacePath() }
      .filter { bazelPathsResolver.workspaceRoot().resolve(it).let { path -> path.isRegularFile() } }
      .map { OutputLocation.Workspace(it) }

  // `//a/b:c.java` -> `a/b/c.java`
  private fun String.bazelFileFormatToWorkspacePath(): String = replace(':', '/').trimStart('/')
}
