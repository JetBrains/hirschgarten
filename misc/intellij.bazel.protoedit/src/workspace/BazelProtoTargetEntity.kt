package org.jetbrains.bazel.protobuf.workspace

import com.intellij.openapi.util.NlsSafe
import com.intellij.platform.workspace.storage.SymbolicEntityId
import com.intellij.platform.workspace.storage.WorkspaceEntity
import com.intellij.platform.workspace.storage.WorkspaceEntityWithSymbolicId
import com.intellij.platform.workspace.storage.annotations.IndexVfu
import com.intellij.platform.workspace.storage.annotations.Parent
import com.intellij.platform.workspace.storage.url.VirtualFileUrl
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import org.jetbrains.bazel.workspacemodel.entities.WorkspaceModelTargetKey

@ApiStatus.Internal
data class BazelProtoTargetId(val targetKey: WorkspaceModelTargetKey) : SymbolicEntityId<BazelProtoTargetEntity> {
  override val presentableName: @NlsSafe String
    get() = targetKey.toWorkspaceTarget().toString()
}

@ApiStatus.Internal
interface BazelProtoTargetEntity : WorkspaceEntityWithSymbolicId {
  override val symbolicId: BazelProtoTargetId
    get() = BazelProtoTargetId(_targetKey)

  val _targetKey: WorkspaceModelTargetKey
  val dependencies: List<BazelProtoTargetId>
  val sources: List<BazelProtoSourceEntity>
}

@get:ApiStatus.Internal
val BazelProtoTargetEntity.targetKey: WorkspaceTargetKey
  get() = _targetKey.toWorkspaceTarget()

@ApiStatus.Internal
interface BazelProtoSourceEntity : WorkspaceEntity {
  @Parent
  val target: BazelProtoTargetEntity

  val importPath: String

  @IndexVfu
  val file: VirtualFileUrl
  val isSource: Boolean
  val isExternal: Boolean
}
