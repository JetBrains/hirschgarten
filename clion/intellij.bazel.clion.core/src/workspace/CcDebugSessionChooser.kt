package org.jetbrains.bazel.clion.workspace

import com.intellij.execution.RunManager
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.jetbrains.cidr.lang.workspace.OCResolveConfiguration
import com.jetbrains.cidr.lang.workspace.OCResolveConfigurationChooser
import com.jetbrains.cidr.lang.workspace.OCResolveConfigurationSlice
import org.jetbrains.bazel.config.isBazelProject
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.label.RelativeLabel
import org.jetbrains.bazel.label.assumeResolved
import org.jetbrains.bazel.languages.starlark.repomapping.toCanonicalLabel
import org.jetbrains.bazel.run.config.BazelRunConfiguration
import org.jetbrains.bazel.sync.workspace.persistence.WorkspaceSnapshotService
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey

/**
 * Selects the resolve configuration of a file in a Bazel project. The order of preference is:
 * 1. A resolve configuration that holds a target of the selected Bazel run configuration. The debugged target wins.
 * 2. A resolve configuration that holds a target of the last debug session.
 * 3. For an import without target mappings, a resolve configuration in the configuration of such a target.
 */
internal class CcDebugSessionChooser : OCResolveConfigurationChooser {
  override fun selectPreselectedResolveConfiguration(
    project: Project,
    slice: OCResolveConfigurationSlice,
    file: VirtualFile?,
  ): OCResolveConfiguration? {
    if (!project.isBazelProject) return null

    val targets = CcDebugSessionConfigurations.getInstance(project).targets
    val selectedConfiguration = RunManager.getInstanceIfCreated(project)?.selectedConfiguration?.configuration
    val runTargets = (selectedConfiguration as? BazelRunConfiguration)?.targets.orEmpty()
    if (targets.isEmpty() && runTargets.isEmpty()) return null

    val candidates = slice.resolve(project)
    if (candidates.isEmpty()) return null

    val mapping = CcResolveConfigurationTargetsService.getInstance(project).mapping()
                  ?: return selectConfigurationWithoutTargetMappings(candidates, targets)
    val isUnlistedFile = file != null && slice is OCResolveConfigurationSlice.All
    if (runTargets.isNotEmpty() && !isUnlistedFile) {
      selectForRunConfiguration(project, candidates, runTargets, targets, mapping)?.let { return it }
    }
    return selectImportedConfiguration(candidates, targets, mapping)
  }

  private fun selectForRunConfiguration(
    project: Project,
    candidates: List<OCResolveConfiguration>,
    runTargets: List<Label>,
    targets: List<WorkspaceTargetKey>,
    mapping: CcResolveConfigurationTargetsService.Mapping,
  ): OCResolveConfiguration? {
    val snapshot = project.service<WorkspaceSnapshotService>().snapshot.value
    val labels = runTargets.mapNotNull { target ->
      val resolved = if (target is RelativeLabel) target.assumeResolved() else target
      resolved.toCanonicalLabel(snapshot.repoMapping)
    }.toSet()
    if (labels.isEmpty()) return null

    val related = candidates.filter { candidate ->
      val importedLabels = mapping.labelsByConfiguration[candidate.uniqueId] ?: return@filter false
      labels.any { it in importedLabels }
    }
    if (related.isEmpty()) return null

    val debuggedLabel = targets.firstOrNull()?.label
    if (debuggedLabel !in labels) return related.first()

    val debuggedTargets = targets.filter { it.label == debuggedLabel }
    return selectImportedConfiguration(related, debuggedTargets, mapping) ?: related.first()
  }

  private fun selectConfigurationWithoutTargetMappings(
    candidates: List<OCResolveConfiguration>,
    targets: List<WorkspaceTargetKey>,
  ): OCResolveConfiguration? {
    if (targets.isEmpty()) return null

    val candidatesByConfigurationId = candidates.groupBy { it.getCcIdentifier()?.configurationId }
    return targets.firstNotNullOfOrNull { target ->
      val label = target.label.toString()
      candidatesByConfigurationId[target.configuration]?.singleOrNull { it.name == label || it.name.startsWith("$label ") }
    } ?: targets.firstNotNullOfOrNull { target ->
      candidatesByConfigurationId[target.configuration]?.singleOrNull()
    }
  }

  private fun selectImportedConfiguration(
    candidates: List<OCResolveConfiguration>,
    targets: List<WorkspaceTargetKey>,
    mapping: CcResolveConfigurationTargetsService.Mapping,
  ): OCResolveConfiguration? {
    return targets.firstNotNullOfOrNull { target ->
      val id = mapping.configurationByTarget[target] ?: return@firstNotNullOfOrNull null
      candidates.firstOrNull { it.uniqueId == id }
    }
  }
}
