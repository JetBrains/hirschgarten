@file:JvmName("BazelProtoSourceEntityModifications")

package org.jetbrains.bazel.protobuf.workspace

import com.intellij.platform.workspace.storage.EntitySource
import com.intellij.platform.workspace.storage.EntityType
import com.intellij.platform.workspace.storage.GeneratedCodeApiVersion
import com.intellij.platform.workspace.storage.MutableEntityStorage
import com.intellij.platform.workspace.storage.WorkspaceEntityBuilder
import com.intellij.platform.workspace.storage.url.VirtualFileUrl
import org.jetbrains.annotations.ApiStatus.Internal
import org.jetbrains.bazel.protobuf.workspace.impl.BazelProtoSourceEntityImpl

@Internal
@GeneratedCodeApiVersion(3)
interface BazelProtoSourceEntityBuilder : WorkspaceEntityBuilder<BazelProtoSourceEntity> {
  var target: BazelProtoTargetEntityBuilder
  var importPath: String
  var file: VirtualFileUrl
  var isSource: Boolean
  var isExternal: Boolean
}

internal object BazelProtoSourceEntityType : EntityType<BazelProtoSourceEntity, BazelProtoSourceEntityBuilder>() {
  override val entityImplClass: Class<*> get() = BazelProtoSourceEntityImpl::class.java
  override val entityImplBuilderClass: Class<*> get() = BazelProtoSourceEntityImpl.Builder::class.java
  operator fun invoke(
    importPath: String,
    file: VirtualFileUrl,
    isSource: Boolean,
    isExternal: Boolean,
    entitySource: EntitySource,
    init: (BazelProtoSourceEntityBuilder.() -> Unit)? = null,
  ): BazelProtoSourceEntityBuilder {
    val builder = builder()
    builder.importPath = importPath
    builder.file = file
    builder.isSource = isSource
    builder.isExternal = isExternal
    builder.entitySource = entitySource
    init?.invoke(builder)
    return builder
  }
}

@Internal
fun MutableEntityStorage.modifyBazelProtoSourceEntity(
  entity: BazelProtoSourceEntity,
  modification: BazelProtoSourceEntityBuilder.() -> Unit,
): BazelProtoSourceEntity = modifyEntity(BazelProtoSourceEntityBuilder::class.java, entity, modification)

@Internal
@JvmOverloads
@JvmName("createBazelProtoSourceEntity")
fun BazelProtoSourceEntity(
  importPath: String,
  file: VirtualFileUrl,
  isSource: Boolean,
  isExternal: Boolean,
  entitySource: EntitySource,
  init: (BazelProtoSourceEntityBuilder.() -> Unit)? = null,
): BazelProtoSourceEntityBuilder = BazelProtoSourceEntityType(importPath, file, isSource, isExternal, entitySource, init)
