@file:OptIn(EntityStorageInstrumentationApi::class)

package org.jetbrains.bazel.protobuf.workspace.impl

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
import com.intellij.platform.workspace.storage.instrumentation.EntityStorageInstrumentationApi
import com.intellij.platform.workspace.storage.metadata.model.EntityMetadata
import com.intellij.platform.workspace.storage.url.VirtualFileUrl
import org.jetbrains.annotations.ApiStatus.Internal
import org.jetbrains.bazel.protobuf.workspace.BazelProtoSourceEntity
import org.jetbrains.bazel.protobuf.workspace.BazelProtoSourceEntityBuilder
import org.jetbrains.bazel.protobuf.workspace.BazelProtoTargetEntity
import org.jetbrains.bazel.protobuf.workspace.BazelProtoTargetEntityBuilder

@Internal
@GeneratedCodeApiVersion(3)
@GeneratedCodeImplVersion(7)
@OptIn(WorkspaceEntityInternalApi::class)
internal class BazelProtoSourceEntityImpl(private val dataSource: BazelProtoSourceEntityData) : BazelProtoSourceEntity,
                                                                                                WorkspaceEntityBase(dataSource) {
  private companion object {
    internal val TARGET_CONNECTION_ID: ConnectionId = ConnectionId.create(
      BazelProtoTargetEntity::class.java,
      BazelProtoSourceEntity::class.java,
      ConnectionId.ConnectionType.ONE_TO_MANY,
      false,
    )
    private val connections = listOf<ConnectionId>(TARGET_CONNECTION_ID)
  }

  override val target: BazelProtoTargetEntity
    get() = getParent(TARGET_CONNECTION_ID) ?: error("Parent target not found for BazelProtoSourceEntity")
  override val importPath: String
    get() {
      readField("importPath")
      return dataSource.importPath
    }
  override val file: VirtualFileUrl
    get() {
      readField("file")
      return dataSource.file
    }
  override val isSource: Boolean
    get() {
      readField("isSource")
      return dataSource.isSource
    }
  override val isExternal: Boolean
    get() {
      readField("isExternal")
      return dataSource.isExternal
    }
  override val entitySource: EntitySource
    get() {
      readField("entitySource")
      return dataSource.entitySource
    }

  override fun connectionIdList(): List<ConnectionId> {
    return connections
  }

  internal class Builder(result: BazelProtoSourceEntityData?) :
    ModifiableWorkspaceEntityBase<BazelProtoSourceEntity, BazelProtoSourceEntityData>(result), BazelProtoSourceEntityBuilder {
    internal constructor() : this(BazelProtoSourceEntityData())

    override fun checkInitialization() {
      if (!getEntityData().isEntitySourceInitialized()) {
        error("Field WorkspaceEntity#entitySource should be initialized")
      }
      if (getParent(TARGET_CONNECTION_ID) == null) {
        error("Field BazelProtoSourceEntity#target should be initialized")
      }
      if (!getEntityData().isImportPathInitialized()) {
        error("Field BazelProtoSourceEntity#importPath should be initialized")
      }
      if (!getEntityData().isFileInitialized()) {
        error("Field BazelProtoSourceEntity#file should be initialized")
      }
    }

    override fun connectionIdList(): List<ConnectionId> {
      return connections
    }

    override fun relabel(dataSource: WorkspaceEntity, parents: Set<WorkspaceEntity>?) {
      dataSource as BazelProtoSourceEntity
      if (this.entitySource != dataSource.entitySource) this.entitySource = dataSource.entitySource
      if (this.importPath != dataSource.importPath) this.importPath = dataSource.importPath
      if (this.file != dataSource.file) this.file = dataSource.file
      if (this.isSource != dataSource.isSource) this.isSource = dataSource.isSource
      if (this.isExternal != dataSource.isExternal) this.isExternal = dataSource.isExternal
      updateChildToParentReferences(parents)
    }

    override fun collectVirtualFileUrls(): Set<VirtualFileUrl> {
      return setOf(this.file)
    }

    override var target: BazelProtoTargetEntityBuilder
      get() = getParent(TARGET_CONNECTION_ID) as? BazelProtoTargetEntityBuilder ?: error("target is null for BazelProtoSourceEntity")
      set(value) {
        changeParentOfMany(value, TARGET_CONNECTION_ID)
        addChangedProperty("target")
      }
    override var importPath: String
      get() = getEntityData().importPath
      set(value) {
        checkModificationAllowed()
        getEntityData(true).importPath = value
        addChangedProperty("importPath")
      }
    override var file: VirtualFileUrl
      get() = getEntityData().file
      set(value) {
        checkModificationAllowed()
        getEntityData(true).file = value
        addChangedProperty("file")
        if (inDiff()) {
          index(this, collectVirtualFileUrls())
        }
      }
    override var isSource: Boolean
      get() = getEntityData().isSource
      set(value) {
        checkModificationAllowed()
        getEntityData(true).isSource = value
        addChangedProperty("isSource")
      }
    override var isExternal: Boolean
      get() = getEntityData().isExternal
      set(value) {
        checkModificationAllowed()
        getEntityData(true).isExternal = value
        addChangedProperty("isExternal")
      }

    override fun getEntityClass(): Class<BazelProtoSourceEntity> = BazelProtoSourceEntity::class.java
  }
}

@OptIn(WorkspaceEntityInternalApi::class)
internal class BazelProtoSourceEntityData : WorkspaceEntityData<BazelProtoSourceEntity>() {
  lateinit var importPath: String
  lateinit var file: VirtualFileUrl
  var isSource: Boolean = false
  var isExternal: Boolean = false
  internal fun isImportPathInitialized(): Boolean = ::importPath.isInitialized
  internal fun isFileInitialized(): Boolean = ::file.isInitialized
  override fun newInstance(): BazelProtoSourceEntity = BazelProtoSourceEntityImpl(this)
  override fun newBuilderInstance(): ModifiableWorkspaceEntityBase<BazelProtoSourceEntity, *> = BazelProtoSourceEntityImpl.Builder(null)
  override fun getMetadata(): EntityMetadata {
    return MetadataStorageImpl.getMetadataByTypeFqn("org.jetbrains.bazel.protobuf.workspace.BazelProtoSourceEntity") as EntityMetadata
  }

  override fun getEntityInterface(): Class<out WorkspaceEntity> {
    return BazelProtoSourceEntity::class.java
  }

  override fun createDetachedEntity(parents: List<WorkspaceEntityBuilder<*>>): WorkspaceEntityBuilder<*> {
    return BazelProtoSourceEntity(importPath, file, isSource, isExternal, entitySource) {
      parents.filterIsInstance<BazelProtoTargetEntityBuilder>().singleOrNull()?.let { this.target = it }
    }
  }

  override fun getRequiredParents(): List<Class<out WorkspaceEntity>> {
    val res = mutableListOf<Class<out WorkspaceEntity>>()
    res.add(BazelProtoTargetEntity::class.java)
    return res
  }

  override fun equals(other: Any?): Boolean {
    if (other == null) return false
    if (this.javaClass != other.javaClass) return false
    other as BazelProtoSourceEntityData
    if (this.entitySource != other.entitySource) return false
    if (this.importPath != other.importPath) return false
    if (this.file != other.file) return false
    if (this.isSource != other.isSource) return false
    if (this.isExternal != other.isExternal) return false
    return true
  }

  override fun equalsIgnoringEntitySource(other: Any?): Boolean {
    if (other == null) return false
    if (this.javaClass != other.javaClass) return false
    other as BazelProtoSourceEntityData
    if (this.importPath != other.importPath) return false
    if (this.file != other.file) return false
    if (this.isSource != other.isSource) return false
    if (this.isExternal != other.isExternal) return false
    return true
  }

  override fun hashCode(): Int {
    var result = entitySource.hashCode()
    result = 31 * result + importPath.hashCode()
    result = 31 * result + file.hashCode()
    result = 31 * result + isSource.hashCode()
    result = 31 * result + isExternal.hashCode()
    return result
  }

  override fun hashCodeIgnoringEntitySource(): Int {
    var result = javaClass.hashCode()
    result = 31 * result + importPath.hashCode()
    result = 31 * result + file.hashCode()
    result = 31 * result + isSource.hashCode()
    result = 31 * result + isExternal.hashCode()
    return result
  }
}
