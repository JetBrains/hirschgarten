package org.jetbrains.bazel.protobuf.workspace

import com.intellij.platform.workspace.storage.EntityStorage
import com.intellij.workspaceModel.core.fileIndex.WorkspaceFileIndexContributor
import com.intellij.workspaceModel.core.fileIndex.WorkspaceFileKind
import com.intellij.workspaceModel.core.fileIndex.WorkspaceFileSetRegistrar

internal class BazelProtoWorkspaceFileIndexContributor : WorkspaceFileIndexContributor<BazelProtoSourceEntity> {
  override val entityClass: Class<BazelProtoSourceEntity> = BazelProtoSourceEntity::class.java

  override fun registerFileSets(entity: BazelProtoSourceEntity, registrar: WorkspaceFileSetRegistrar, storage: EntityStorage) {
    if (!entity.isExternal) {
      return
    }
    registrar.registerFileSet(
      root = entity.file,
      kind = WorkspaceFileKind.EXTERNAL_SOURCE,
      entity = entity,
      customData = null,
    )
  }
}
