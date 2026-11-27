package org.jetbrains.bazel.workspace

import com.intellij.platform.workspace.storage.EntityStorage
import com.intellij.workspaceModel.core.fileIndex.WorkspaceFileIndexContributor
import com.intellij.workspaceModel.core.fileIndex.WorkspaceFileSetRegistrar
import org.jetbrains.bazel.workspacemodel.entities.BazelSymlinkExcludeEntity

internal class BazelSymlinkExcludeWorkspaceFileIndexContributor : WorkspaceFileIndexContributor<BazelSymlinkExcludeEntity> {
  override val entityClass: Class<BazelSymlinkExcludeEntity> = BazelSymlinkExcludeEntity::class.java

  override fun registerFileSets(entity: BazelSymlinkExcludeEntity, registrar: WorkspaceFileSetRegistrar, storage: EntityStorage) {
    registrar.registerExcludedRoot(excludedRoot = entity.symlink, entity = entity)
  }
}
