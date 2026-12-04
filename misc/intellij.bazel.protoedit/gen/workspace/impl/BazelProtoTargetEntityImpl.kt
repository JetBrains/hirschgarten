@file:OptIn(EntityStorageInstrumentationApi::class)

package org.jetbrains.bazel.protobuf.workspace.impl

import com.intellij.platform.workspace.storage.ConnectionId
import com.intellij.platform.workspace.storage.EntitySource
import com.intellij.platform.workspace.storage.GeneratedCodeApiVersion
import com.intellij.platform.workspace.storage.GeneratedCodeImplVersion
import com.intellij.platform.workspace.storage.SymbolicEntityId
import com.intellij.platform.workspace.storage.WorkspaceEntity
import com.intellij.platform.workspace.storage.WorkspaceEntityBuilder
import com.intellij.platform.workspace.storage.WorkspaceEntityInternalApi
import com.intellij.platform.workspace.storage.impl.ModifiableWorkspaceEntityBase
import com.intellij.platform.workspace.storage.impl.SoftLinkable
import com.intellij.platform.workspace.storage.impl.WorkspaceEntityBase
import com.intellij.platform.workspace.storage.impl.WorkspaceEntityData
import com.intellij.platform.workspace.storage.impl.containers.MutableWorkspaceList
import com.intellij.platform.workspace.storage.impl.containers.toMutableWorkspaceList
import com.intellij.platform.workspace.storage.impl.indices.WorkspaceMutableIndex
import com.intellij.platform.workspace.storage.instrumentation.EntityStorageInstrumentationApi
import com.intellij.platform.workspace.storage.metadata.model.EntityMetadata
import org.jetbrains.annotations.ApiStatus.Internal
import org.jetbrains.bazel.protobuf.workspace.BazelProtoSourceEntity
import org.jetbrains.bazel.protobuf.workspace.BazelProtoSourceEntityBuilder
import org.jetbrains.bazel.protobuf.workspace.BazelProtoTargetEntity
import org.jetbrains.bazel.protobuf.workspace.BazelProtoTargetEntityBuilder
import org.jetbrains.bazel.protobuf.workspace.BazelProtoTargetId
import org.jetbrains.bazel.workspacemodel.entities.WorkspaceModelTargetKey

@Internal
@GeneratedCodeApiVersion(3)
@GeneratedCodeImplVersion(7)
@OptIn(WorkspaceEntityInternalApi::class)
internal class BazelProtoTargetEntityImpl(private val dataSource: BazelProtoTargetEntityData) : BazelProtoTargetEntity,
                                                                                                WorkspaceEntityBase(dataSource) {
  private companion object {
    internal val SOURCES_CONNECTION_ID: ConnectionId = ConnectionId.create(
      BazelProtoTargetEntity::class.java,
      BazelProtoSourceEntity::class.java,
      ConnectionId.ConnectionType.ONE_TO_MANY,
      false,
    )
    private val connections = listOf<ConnectionId>(SOURCES_CONNECTION_ID)
  }

  override val symbolicId: BazelProtoTargetId = super.symbolicId
  override val _targetKey: WorkspaceModelTargetKey
    get() {
      readField("_targetKey")
      return dataSource._targetKey
    }
  override val dependencies: List<BazelProtoTargetId>
    get() {
      readField("dependencies")
      return dataSource.dependencies
    }
  override val sources: List<BazelProtoSourceEntity>
    get() = getChildren(SOURCES_CONNECTION_ID) ?: error("Children list sources not found for BazelProtoTargetEntity")
  override val entitySource: EntitySource
    get() {
      readField("entitySource")
      return dataSource.entitySource
    }

  override fun connectionIdList(): List<ConnectionId> {
    return connections
  }

  internal class Builder(result: BazelProtoTargetEntityData?) :
    ModifiableWorkspaceEntityBase<BazelProtoTargetEntity, BazelProtoTargetEntityData>(result), BazelProtoTargetEntityBuilder {
    internal constructor() : this(BazelProtoTargetEntityData())

    override fun checkInitialization() {
      if (!getEntityData().isEntitySourceInitialized()) {
        error("Field WorkspaceEntity#entitySource should be initialized")
      }
      if (!getEntityData().is_targetKeyInitialized()) {
        error("Field BazelProtoTargetEntity#_targetKey should be initialized")
      }
      if (!getEntityData().isDependenciesInitialized()) {
        error("Field BazelProtoTargetEntity#dependencies should be initialized")
      }
    }

    override fun connectionIdList(): List<ConnectionId> {
      return connections
    }

    override fun afterModification() {
      val collection_dependencies = getEntityData().dependencies
      if (collection_dependencies is MutableWorkspaceList<*>) {
        collection_dependencies.cleanModificationUpdateAction()
      }
    }

    override fun relabel(dataSource: WorkspaceEntity, parents: Set<WorkspaceEntity>?) {
      dataSource as BazelProtoTargetEntity
      if (this.entitySource != dataSource.entitySource) this.entitySource = dataSource.entitySource
      if (this._targetKey != dataSource._targetKey) this._targetKey = dataSource._targetKey
      if (this.dependencies != dataSource.dependencies) this.dependencies = dataSource.dependencies.toMutableList()
      updateChildToParentReferences(parents)
    }

    override var _targetKey: WorkspaceModelTargetKey
      get() = getEntityData()._targetKey
      set(value) {
        checkModificationAllowed()
        getEntityData(true)._targetKey = value
        addChangedProperty("_targetKey")
      }
    private val dependenciesUpdater: (value: List<BazelProtoTargetId>) -> Unit = { value ->
      addChangedProperty("dependencies")
    }
    override var dependencies: MutableList<BazelProtoTargetId>
      get() {
        val collection_dependencies = getEntityData().dependencies
        if (collection_dependencies !is MutableWorkspaceList) return collection_dependencies
        if (outOfDiffOrModifiable()) {
          collection_dependencies.setModificationUpdateAction(dependenciesUpdater)
        }
        else {
          collection_dependencies.cleanModificationUpdateAction()
        }
        return collection_dependencies
      }
      set(value) {
        checkModificationAllowed()
        getEntityData(true).dependencies = value
        dependenciesUpdater.invoke(value)
      }
    override var sources: List<BazelProtoSourceEntityBuilder>
      @Suppress("UNCHECKED_CAST")
      get() = getChildren(SOURCES_CONNECTION_ID) as List<BazelProtoSourceEntityBuilder>
      set(value) {
        changeChildren(value, SOURCES_CONNECTION_ID)
        addChangedProperty("sources")
      }

    override fun getEntityClass(): Class<BazelProtoTargetEntity> = BazelProtoTargetEntity::class.java
  }
}

@OptIn(WorkspaceEntityInternalApi::class)
internal class BazelProtoTargetEntityData : WorkspaceEntityData<BazelProtoTargetEntity>(), SoftLinkable {
  lateinit var _targetKey: WorkspaceModelTargetKey
  lateinit var dependencies: MutableList<BazelProtoTargetId>
  internal fun is_targetKeyInitialized(): Boolean = ::_targetKey.isInitialized
  internal fun isDependenciesInitialized(): Boolean = ::dependencies.isInitialized
  override fun getLinks(): Set<SymbolicEntityId<*>> {
    val result = HashSet<SymbolicEntityId<*>>()
    for (item in dependencies) {
      result.add(item)
    }
    return result
  }

  override fun index(index: WorkspaceMutableIndex<SymbolicEntityId<*>>) {
    for (item in dependencies) {
      index.index(this, item)
    }
  }

  override fun updateLinksIndex(prev: Set<SymbolicEntityId<*>>, index: WorkspaceMutableIndex<SymbolicEntityId<*>>) {
    val mutablePreviousSet = HashSet(prev)
    for (item in dependencies) {
      val removedItem_item = mutablePreviousSet.remove(item)
      if (!removedItem_item) {
        index.index(this, item)
      }
    }
    for (removed in mutablePreviousSet) {
      index.remove(this, removed)
    }
  }

  override fun updateLink(oldLink: SymbolicEntityId<*>, newLink: SymbolicEntityId<*>): Boolean {
    var changed = false
    val dependencies_data = dependencies.map {
      val it_data = if (it == oldLink) {
        changed = true
        newLink as BazelProtoTargetId
      }
      else {
        null
      }
      if (it_data != null) {
        it_data
      }
      else {
        it
      }
    }

    if (dependencies_data != null) {
      dependencies = dependencies_data as MutableList<BazelProtoTargetId>
    }
    return changed
  }

  override fun newInstance(): BazelProtoTargetEntity = BazelProtoTargetEntityImpl(this)
  override fun newBuilderInstance(): ModifiableWorkspaceEntityBase<BazelProtoTargetEntity, *> = BazelProtoTargetEntityImpl.Builder(null)
  override fun getMetadata(): EntityMetadata {
    return MetadataStorageImpl.getMetadataByTypeFqn("org.jetbrains.bazel.protobuf.workspace.BazelProtoTargetEntity") as EntityMetadata
  }

  override fun clone(): BazelProtoTargetEntityData {
    val clonedEntity = super.clone()
    clonedEntity as BazelProtoTargetEntityData
    clonedEntity.dependencies = clonedEntity.dependencies.toMutableWorkspaceList()
    return clonedEntity
  }

  override fun getEntityInterface(): Class<out WorkspaceEntity> {
    return BazelProtoTargetEntity::class.java
  }

  override fun createDetachedEntity(parents: List<WorkspaceEntityBuilder<*>>): WorkspaceEntityBuilder<*> {
    return BazelProtoTargetEntity(_targetKey, dependencies, entitySource)
  }

  override fun equals(other: Any?): Boolean {
    if (other == null) return false
    if (this.javaClass != other.javaClass) return false
    other as BazelProtoTargetEntityData
    if (this.entitySource != other.entitySource) return false
    if (this._targetKey != other._targetKey) return false
    if (this.dependencies != other.dependencies) return false
    return true
  }

  override fun equalsIgnoringEntitySource(other: Any?): Boolean {
    if (other == null) return false
    if (this.javaClass != other.javaClass) return false
    other as BazelProtoTargetEntityData
    if (this._targetKey != other._targetKey) return false
    if (this.dependencies != other.dependencies) return false
    return true
  }

  override fun hashCode(): Int {
    var result = entitySource.hashCode()
    result = 31 * result + _targetKey.hashCode()
    result = 31 * result + dependencies.hashCode()
    return result
  }

  override fun hashCodeIgnoringEntitySource(): Int {
    var result = javaClass.hashCode()
    result = 31 * result + _targetKey.hashCode()
    result = 31 * result + dependencies.hashCode()
    return result
  }
}
