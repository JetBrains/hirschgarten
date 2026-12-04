@file:JvmName("CcResolveConfigurationTargetsEntityModifications")

package org.jetbrains.bazel.clion.workspace.entities

import com.intellij.platform.workspace.storage.EntitySource
import com.intellij.platform.workspace.storage.EntityType
import com.intellij.platform.workspace.storage.GeneratedCodeApiVersion
import com.intellij.platform.workspace.storage.MutableEntityStorage
import com.intellij.platform.workspace.storage.WorkspaceEntityBuilder
import com.intellij.platform.workspace.storage.impl.containers.toMutableWorkspaceList
import org.jetbrains.annotations.ApiStatus.Internal
import org.jetbrains.bazel.clion.workspace.entities.impl.CcResolveConfigurationTargetsEntityImpl
import org.jetbrains.bazel.workspacemodel.entities.WorkspaceModelTargetKey

@Internal
@GeneratedCodeApiVersion(3)
interface CcResolveConfigurationTargetsEntityBuilder : WorkspaceEntityBuilder<CcResolveConfigurationTargetsEntity> {
  override var entitySource: EntitySource
  var resolveConfigurationId: String
  var targetKeys: MutableList<WorkspaceModelTargetKey>
}

internal object CcResolveConfigurationTargetsEntityType :
  EntityType<CcResolveConfigurationTargetsEntity, CcResolveConfigurationTargetsEntityBuilder>() {
  override val entityImplClass: Class<*> get() = CcResolveConfigurationTargetsEntityImpl::class.java
  override val entityImplBuilderClass: Class<*> get() = CcResolveConfigurationTargetsEntityImpl.Builder::class.java
  operator fun invoke(
    resolveConfigurationId: String,
    targetKeys: List<WorkspaceModelTargetKey>,
    entitySource: EntitySource,
    init: (CcResolveConfigurationTargetsEntityBuilder.() -> Unit)? = null,
  ): CcResolveConfigurationTargetsEntityBuilder {
    val builder = builder()
    builder.resolveConfigurationId = resolveConfigurationId
    builder.targetKeys = targetKeys.toMutableWorkspaceList()
    builder.entitySource = entitySource
    init?.invoke(builder)
    return builder
  }
}

@Internal
fun MutableEntityStorage.modifyCcResolveConfigurationTargetsEntity(
  entity: CcResolveConfigurationTargetsEntity,
  modification: CcResolveConfigurationTargetsEntityBuilder.() -> Unit,
): CcResolveConfigurationTargetsEntity = modifyEntity(CcResolveConfigurationTargetsEntityBuilder::class.java, entity, modification)

@Internal
@JvmOverloads
@JvmName("createCcResolveConfigurationTargetsEntity")
fun CcResolveConfigurationTargetsEntity(
  resolveConfigurationId: String,
  targetKeys: List<WorkspaceModelTargetKey>,
  entitySource: EntitySource,
  init: (CcResolveConfigurationTargetsEntityBuilder.() -> Unit)? = null,
): CcResolveConfigurationTargetsEntityBuilder =
  CcResolveConfigurationTargetsEntityType(resolveConfigurationId, targetKeys, entitySource, init)
