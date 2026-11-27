@file:JvmName("BazelSymlinkExcludeEntityModifications")

package org.jetbrains.bazel.workspacemodel.entities

import com.intellij.platform.workspace.storage.EntitySource
import com.intellij.platform.workspace.storage.EntityType
import com.intellij.platform.workspace.storage.GeneratedCodeApiVersion
import com.intellij.platform.workspace.storage.MutableEntityStorage
import com.intellij.platform.workspace.storage.WorkspaceEntityBuilder
import com.intellij.platform.workspace.storage.url.VirtualFileUrl
import org.jetbrains.annotations.ApiStatus.Internal
import org.jetbrains.bazel.workspacemodel.entities.impl.BazelSymlinkExcludeEntityImpl

@Internal
@GeneratedCodeApiVersion(3)
interface BazelSymlinkExcludeEntityBuilder : WorkspaceEntityBuilder<BazelSymlinkExcludeEntity> {
  var symlink: VirtualFileUrl
}

internal object BazelSymlinkExcludeEntityType : EntityType<BazelSymlinkExcludeEntity, BazelSymlinkExcludeEntityBuilder>() {
  override val entityImplClass: Class<*> get() = BazelSymlinkExcludeEntityImpl::class.java
  override val entityImplBuilderClass: Class<*> get() = BazelSymlinkExcludeEntityImpl.Builder::class.java
  operator fun invoke(
    symlink: VirtualFileUrl,
    entitySource: EntitySource,
    init: (BazelSymlinkExcludeEntityBuilder.() -> Unit)? = null,
  ): BazelSymlinkExcludeEntityBuilder {
    val builder = builder()
    builder.symlink = symlink
    builder.entitySource = entitySource
    init?.invoke(builder)
    return builder
  }
}

@Internal
fun MutableEntityStorage.modifyBazelSymlinkExcludeEntity(
  entity: BazelSymlinkExcludeEntity,
  modification: BazelSymlinkExcludeEntityBuilder.() -> Unit,
): BazelSymlinkExcludeEntity = modifyEntity(BazelSymlinkExcludeEntityBuilder::class.java, entity, modification)

@Internal
@JvmOverloads
@JvmName("createBazelSymlinkExcludeEntity")
fun BazelSymlinkExcludeEntity(
  symlink: VirtualFileUrl,
  entitySource: EntitySource,
  init: (BazelSymlinkExcludeEntityBuilder.() -> Unit)? = null,
): BazelSymlinkExcludeEntityBuilder = BazelSymlinkExcludeEntityType(symlink, entitySource, init)
