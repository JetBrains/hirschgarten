@file:OptIn(EntityStorageInstrumentationApi::class)

package org.jetbrains.bazel.clion.workspace.entities.impl

import com.intellij.platform.workspace.storage.ConnectionId
import com.intellij.platform.workspace.storage.EntitySource
import com.intellij.platform.workspace.storage.GeneratedCodeApiVersion
import com.intellij.platform.workspace.storage.GeneratedCodeImplVersion
import com.intellij.platform.workspace.storage.WorkspaceEntity
import com.intellij.platform.workspace.storage.WorkspaceEntityBuilder
import com.intellij.platform.workspace.storage.WorkspaceEntityInternalApi
import com.intellij.platform.workspace.storage.impl.ModifiableWorkspaceEntityBase
import com.intellij.platform.workspace.storage.impl.WorkspaceEntityBase
import com.intellij.platform.workspace.storage.impl.WorkspaceEntityData
import com.intellij.platform.workspace.storage.impl.containers.MutableWorkspaceList
import com.intellij.platform.workspace.storage.impl.containers.toMutableWorkspaceList
import com.intellij.platform.workspace.storage.instrumentation.EntityStorageInstrumentationApi
import com.intellij.platform.workspace.storage.metadata.model.EntityMetadata
import org.jetbrains.annotations.ApiStatus.Internal
import org.jetbrains.bazel.clion.workspace.entities.CcResolveConfigurationTargetsEntity
import org.jetbrains.bazel.clion.workspace.entities.CcResolveConfigurationTargetsEntityBuilder
import org.jetbrains.bazel.workspacemodel.entities.WorkspaceModelTargetKey

@Internal
@GeneratedCodeApiVersion(3)
@GeneratedCodeImplVersion(7)
@OptIn(WorkspaceEntityInternalApi::class)
internal class CcResolveConfigurationTargetsEntityImpl(private val dataSource: CcResolveConfigurationTargetsEntityData) :
  CcResolveConfigurationTargetsEntity, WorkspaceEntityBase(dataSource) {

  override val resolveConfigurationId: String
    get() {
      readField("resolveConfigurationId")
      return dataSource.resolveConfigurationId
    }
  override val targetKeys: List<WorkspaceModelTargetKey>
    get() {
      readField("targetKeys")
      return dataSource.targetKeys
    }
  override val entitySource: EntitySource
    get() {
      readField("entitySource")
      return dataSource.entitySource
    }

  override fun connectionIdList(): List<ConnectionId> {
    return emptyList()
  }

  internal class Builder(result: CcResolveConfigurationTargetsEntityData?) :
    ModifiableWorkspaceEntityBase<CcResolveConfigurationTargetsEntity, CcResolveConfigurationTargetsEntityData>(result),
    CcResolveConfigurationTargetsEntityBuilder {
    internal constructor() : this(CcResolveConfigurationTargetsEntityData())

    override fun checkInitialization() {
      val _diff = diff
      if (!getEntityData().isEntitySourceInitialized()) {
        error("Field WorkspaceEntity#entitySource should be initialized")
      }
      if (!getEntityData().isResolveConfigurationIdInitialized()) {
        error("Field CcResolveConfigurationTargetsEntity#resolveConfigurationId should be initialized")
      }
      if (!getEntityData().isTargetKeysInitialized()) {
        error("Field CcResolveConfigurationTargetsEntity#targetKeys should be initialized")
      }
    }

    override fun connectionIdList(): List<ConnectionId> {
      return emptyList()
    }

    override fun afterModification() {
      val collection_targetKeys = getEntityData().targetKeys
      if (collection_targetKeys is MutableWorkspaceList<*>) {
        collection_targetKeys.cleanModificationUpdateAction()
      }
    }

    // Relabeling code, move information from dataSource to this builder
    override fun relabel(dataSource: WorkspaceEntity, parents: Set<WorkspaceEntity>?) {
      dataSource as CcResolveConfigurationTargetsEntity
      if (this.entitySource != dataSource.entitySource) this.entitySource = dataSource.entitySource
      if (this.resolveConfigurationId != dataSource.resolveConfigurationId) this.resolveConfigurationId = dataSource.resolveConfigurationId
      if (this.targetKeys != dataSource.targetKeys) this.targetKeys = dataSource.targetKeys.toMutableList()
      updateChildToParentReferences(parents)
    }

    override var entitySource: EntitySource
      get() = getEntityData().entitySource
      set(value) {
        checkModificationAllowed()
        getEntityData(true).entitySource = value
        changedProperty.add("entitySource")
      }
    override var resolveConfigurationId: String
      get() = getEntityData().resolveConfigurationId
      set(value) {
        checkModificationAllowed()
        getEntityData(true).resolveConfigurationId = value
        changedProperty.add("resolveConfigurationId")
      }
    private val targetKeysUpdater: (value: List<WorkspaceModelTargetKey>) -> Unit = { value ->
      changedProperty.add("targetKeys")
    }
    override var targetKeys: MutableList<WorkspaceModelTargetKey>
      get() {
        val collection_targetKeys = getEntityData().targetKeys
        if (collection_targetKeys !is MutableWorkspaceList) return collection_targetKeys
        if (diff == null || modifiable.get()) {
          collection_targetKeys.setModificationUpdateAction(targetKeysUpdater)
        }
        else {
          collection_targetKeys.cleanModificationUpdateAction()
        }
        return collection_targetKeys
      }
      set(value) {
        checkModificationAllowed()
        getEntityData(true).targetKeys = value
        targetKeysUpdater.invoke(value)
      }

    override fun getEntityClass(): Class<CcResolveConfigurationTargetsEntity> = CcResolveConfigurationTargetsEntity::class.java
  }
}

@OptIn(WorkspaceEntityInternalApi::class)
internal class CcResolveConfigurationTargetsEntityData : WorkspaceEntityData<CcResolveConfigurationTargetsEntity>() {
  lateinit var resolveConfigurationId: String
  lateinit var targetKeys: MutableList<WorkspaceModelTargetKey>
  internal fun isResolveConfigurationIdInitialized(): Boolean = ::resolveConfigurationId.isInitialized
  internal fun isTargetKeysInitialized(): Boolean = ::targetKeys.isInitialized
  override fun newInstance(): CcResolveConfigurationTargetsEntity = CcResolveConfigurationTargetsEntityImpl(this)
  override fun newBuilderInstance(): ModifiableWorkspaceEntityBase<CcResolveConfigurationTargetsEntity, *> =
    CcResolveConfigurationTargetsEntityImpl.Builder(null)

  override fun getMetadata(): EntityMetadata {
    return MetadataStorageImpl.getMetadataByTypeFqn("org.jetbrains.bazel.clion.workspace.entities.CcResolveConfigurationTargetsEntity") as EntityMetadata
  }

  override fun clone(): CcResolveConfigurationTargetsEntityData {
    val clonedEntity = super.clone()
    clonedEntity as CcResolveConfigurationTargetsEntityData
    clonedEntity.targetKeys = clonedEntity.targetKeys.toMutableWorkspaceList()
    return clonedEntity
  }

  override fun getEntityInterface(): Class<out WorkspaceEntity> {
    return CcResolveConfigurationTargetsEntity::class.java
  }

  override fun createDetachedEntity(parents: List<WorkspaceEntityBuilder<*>>): WorkspaceEntityBuilder<*> {
    return CcResolveConfigurationTargetsEntity(resolveConfigurationId, targetKeys, entitySource)
  }

  override fun getRequiredParents(): List<Class<out WorkspaceEntity>> {
    val res = mutableListOf<Class<out WorkspaceEntity>>()
    return res
  }

  override fun equals(other: Any?): Boolean {
    if (other == null) return false
    if (this.javaClass != other.javaClass) return false
    other as CcResolveConfigurationTargetsEntityData
    if (this.entitySource != other.entitySource) return false
    if (this.resolveConfigurationId != other.resolveConfigurationId) return false
    if (this.targetKeys != other.targetKeys) return false
    return true
  }

  override fun equalsIgnoringEntitySource(other: Any?): Boolean {
    if (other == null) return false
    if (this.javaClass != other.javaClass) return false
    other as CcResolveConfigurationTargetsEntityData
    if (this.resolveConfigurationId != other.resolveConfigurationId) return false
    if (this.targetKeys != other.targetKeys) return false
    return true
  }

  override fun hashCode(): Int {
    var result = entitySource.hashCode()
    result = 31 * result + resolveConfigurationId.hashCode()
    result = 31 * result + targetKeys.hashCode()
    return result
  }

  override fun hashCodeIgnoringEntitySource(): Int {
    var result = javaClass.hashCode()
    result = 31 * result + resolveConfigurationId.hashCode()
    result = 31 * result + targetKeys.hashCode()
    return result
  }
}
