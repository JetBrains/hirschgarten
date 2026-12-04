package org.jetbrains.bazel.clion.workspace

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.platform.backend.workspace.impl.WorkspaceModelInternal
import com.intellij.platform.backend.workspace.workspaceModel
import com.intellij.platform.workspace.storage.CachedValue
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.clion.workspace.entities.CcResolveConfigurationTargetsEntity
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import java.util.Optional
import kotlin.jvm.optionals.getOrNull

@ApiStatus.Internal
@Service(Service.Level.PROJECT)
class CcResolveConfigurationTargetsService(private val project: Project) {

  class Mapping internal constructor(
    val configurationByTarget: Map<WorkspaceTargetKey, String>,
    val labelsByConfiguration: Map<String, Set<Label>>,
  )

  private val mappingCachedValue = CachedValue { storage ->
    val configurationByTarget = HashMap<WorkspaceTargetKey, String>()
    val labelsByConfiguration = HashMap<String, Set<Label>>()
    for (entity in storage.entities(CcResolveConfigurationTargetsEntity::class.java)) {
      val id = entity.resolveConfigurationId
      val labels = HashSet<Label>()
      for (targetKey in entity.targetKeys) {
        val target = targetKey.toWorkspaceTarget()
        configurationByTarget[target] = id
        labels.add(target.label)
      }
      labelsByConfiguration[id] = labels
    }
    if (labelsByConfiguration.isEmpty()) Optional.empty() else Optional.of(Mapping(configurationByTarget, labelsByConfiguration))
  }

  /** Returns null if the import has no target entities. */
  fun mapping(): Mapping? {
    val workspaceModel = project.workspaceModel
    val entityStorage = (workspaceModel as? WorkspaceModelInternal)?.entityStorage
    val mapping = entityStorage?.cachedValue(mappingCachedValue) ?: mappingCachedValue.source(workspaceModel.currentSnapshot)
    return mapping.getOrNull()
  }

  companion object {
    fun getInstance(project: Project): CcResolveConfigurationTargetsService = project.service()
  }
}
