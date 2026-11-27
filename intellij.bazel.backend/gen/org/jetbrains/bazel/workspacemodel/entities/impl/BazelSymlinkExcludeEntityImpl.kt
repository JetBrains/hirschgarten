@file:OptIn(EntityStorageInstrumentationApi::class)

package org.jetbrains.bazel.workspacemodel.entities.impl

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
import org.jetbrains.bazel.workspacemodel.entities.BazelSymlinkExcludeEntity
import org.jetbrains.bazel.workspacemodel.entities.BazelSymlinkExcludeEntityBuilder

@Internal
@GeneratedCodeApiVersion(3)
@GeneratedCodeImplVersion(7)
@OptIn(WorkspaceEntityInternalApi::class)
internal class BazelSymlinkExcludeEntityImpl(private val dataSource: BazelSymlinkExcludeEntityData) : BazelSymlinkExcludeEntity,
                                                                                                      WorkspaceEntityBase(dataSource) {
  override val symlink: VirtualFileUrl
    get() {
      readField("symlink")
      return dataSource.symlink
    }
  override val entitySource: EntitySource
    get() {
      readField("entitySource")
      return dataSource.entitySource
    }

  internal class Builder(result: BazelSymlinkExcludeEntityData?) :
    ModifiableWorkspaceEntityBase<BazelSymlinkExcludeEntity, BazelSymlinkExcludeEntityData>(result), BazelSymlinkExcludeEntityBuilder {
    internal constructor() : this(BazelSymlinkExcludeEntityData())

    override fun checkInitialization() {
      if (!getEntityData().isEntitySourceInitialized()) {
        error("Field WorkspaceEntity#entitySource should be initialized")
      }
      if (!getEntityData().isSymlinkInitialized()) {
        error("Field BazelSymlinkExcludeEntity#symlink should be initialized")
      }
    }

    override fun relabel(dataSource: WorkspaceEntity, parents: Set<WorkspaceEntity>?) {
      dataSource as BazelSymlinkExcludeEntity
      if (this.entitySource != dataSource.entitySource) this.entitySource = dataSource.entitySource
      if (this.symlink != dataSource.symlink) this.symlink = dataSource.symlink
      updateChildToParentReferences(parents)
    }

    override var symlink: VirtualFileUrl
      get() = getEntityData().symlink
      set(value) {
        checkModificationAllowed()
        getEntityData(true).symlink = value
        addChangedProperty("symlink")
      }

    override fun getEntityClass(): Class<BazelSymlinkExcludeEntity> = BazelSymlinkExcludeEntity::class.java
  }
}

@OptIn(WorkspaceEntityInternalApi::class)
internal class BazelSymlinkExcludeEntityData : WorkspaceEntityData<BazelSymlinkExcludeEntity>() {
  lateinit var symlink: VirtualFileUrl
  internal fun isSymlinkInitialized(): Boolean = ::symlink.isInitialized
  override fun newInstance(): BazelSymlinkExcludeEntity = BazelSymlinkExcludeEntityImpl(this)
  override fun newBuilderInstance(): ModifiableWorkspaceEntityBase<BazelSymlinkExcludeEntity, *> =
    BazelSymlinkExcludeEntityImpl.Builder(null)

  override fun getMetadata(): EntityMetadata {
    return MetadataStorageImpl.getMetadataByTypeFqn("org.jetbrains.bazel.workspacemodel.entities.BazelSymlinkExcludeEntity") as EntityMetadata
  }

  override fun getEntityInterface(): Class<out WorkspaceEntity> {
    return BazelSymlinkExcludeEntity::class.java
  }

  override fun createDetachedEntity(parents: List<WorkspaceEntityBuilder<*>>): WorkspaceEntityBuilder<*> {
    return BazelSymlinkExcludeEntity(symlink, entitySource)
  }

  override fun equals(other: Any?): Boolean {
    if (other == null) return false
    if (this.javaClass != other.javaClass) return false
    other as BazelSymlinkExcludeEntityData
    if (this.entitySource != other.entitySource) return false
    if (this.symlink != other.symlink) return false
    return true
  }

  override fun equalsIgnoringEntitySource(other: Any?): Boolean {
    if (other == null) return false
    if (this.javaClass != other.javaClass) return false
    other as BazelSymlinkExcludeEntityData
    if (this.symlink != other.symlink) return false
    return true
  }

  override fun hashCode(): Int {
    var result = entitySource.hashCode()
    result = 31 * result + symlink.hashCode()
    return result
  }

  override fun hashCodeIgnoringEntitySource(): Int {
    var result = javaClass.hashCode()
    result = 31 * result + symlink.hashCode()
    return result
  }
}
