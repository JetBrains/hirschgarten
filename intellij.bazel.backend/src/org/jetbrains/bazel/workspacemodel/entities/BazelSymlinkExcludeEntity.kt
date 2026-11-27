package org.jetbrains.bazel.workspacemodel.entities

import com.intellij.platform.workspace.storage.EntitySource
import com.intellij.platform.workspace.storage.WorkspaceEntity
import com.intellij.platform.workspace.storage.url.VirtualFileUrl
import org.jetbrains.annotations.ApiStatus

/**
 * A Bazel convenience symlink, for example `bazel-out`, that the project excludes.
 */
@ApiStatus.Internal
interface BazelSymlinkExcludeEntity : WorkspaceEntity {
  val symlink: VirtualFileUrl
}

/**
 * The source of each [BazelSymlinkExcludeEntity].
 * It is not a [BazelEntitySource], so a sync does not replace the entity.
 */
@ApiStatus.Internal
data object BazelSymlinkExcludeEntitySource : EntitySource
