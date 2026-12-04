@file:JvmName("BazelProtoTargetEntityModifications")

package org.jetbrains.bazel.protobuf.workspace

import com.intellij.platform.workspace.storage.EntitySource
import com.intellij.platform.workspace.storage.EntityType
import com.intellij.platform.workspace.storage.GeneratedCodeApiVersion
import com.intellij.platform.workspace.storage.MutableEntityStorage
import com.intellij.platform.workspace.storage.WorkspaceEntityBuilder
import com.intellij.platform.workspace.storage.impl.containers.toMutableWorkspaceList
import org.jetbrains.annotations.ApiStatus.Internal
import org.jetbrains.bazel.protobuf.workspace.impl.BazelProtoTargetEntityImpl
import org.jetbrains.bazel.workspacemodel.entities.WorkspaceModelTargetKey

@Internal
@GeneratedCodeApiVersion(3)
interface BazelProtoTargetEntityBuilder : WorkspaceEntityBuilder<BazelProtoTargetEntity> {
  var _targetKey: WorkspaceModelTargetKey
  var dependencies: MutableList<BazelProtoTargetId>
  var sources: List<BazelProtoSourceEntityBuilder>
  val symbolicId: BazelProtoTargetId
    get() = BazelProtoTargetId(_targetKey)
}

internal object BazelProtoTargetEntityType : EntityType<BazelProtoTargetEntity, BazelProtoTargetEntityBuilder>() {
  override val entityImplClass: Class<*> get() = BazelProtoTargetEntityImpl::class.java
  override val entityImplBuilderClass: Class<*> get() = BazelProtoTargetEntityImpl.Builder::class.java
  operator fun invoke(
    _targetKey: WorkspaceModelTargetKey,
    dependencies: List<BazelProtoTargetId>,
    entitySource: EntitySource,
    init: (BazelProtoTargetEntityBuilder.() -> Unit)? = null,
  ): BazelProtoTargetEntityBuilder {
    val builder = builder()
    builder._targetKey = _targetKey
    builder.dependencies = dependencies.toMutableWorkspaceList()
    builder.entitySource = entitySource
    init?.invoke(builder)
    return builder
  }
}

@Internal
fun MutableEntityStorage.modifyBazelProtoTargetEntity(
  entity: BazelProtoTargetEntity,
  modification: BazelProtoTargetEntityBuilder.() -> Unit,
): BazelProtoTargetEntity = modifyEntity(BazelProtoTargetEntityBuilder::class.java, entity, modification)

@Internal
@JvmOverloads
@JvmName("createBazelProtoTargetEntity")
fun BazelProtoTargetEntity(
  _targetKey: WorkspaceModelTargetKey,
  dependencies: List<BazelProtoTargetId>,
  entitySource: EntitySource,
  init: (BazelProtoTargetEntityBuilder.() -> Unit)? = null,
): BazelProtoTargetEntityBuilder = BazelProtoTargetEntityType(_targetKey, dependencies, entitySource, init)
