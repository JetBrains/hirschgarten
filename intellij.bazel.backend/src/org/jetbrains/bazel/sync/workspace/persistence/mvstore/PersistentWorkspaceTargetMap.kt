package org.jetbrains.bazel.sync.workspace.persistence.mvstore

import org.jetbrains.bazel.sync.workspace.persistence.WorkspaceTargetMap
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import org.jetbrains.bsp.protocol.BuildTarget
import org.jetbrains.bsp.protocol.BuildTargetData
import org.jetbrains.bsp.protocol.BuildTargetInfo

internal class PersistentWorkspaceTargetMap(val source: SnapshotSource) : WorkspaceTargetMap {
  override fun findTargetInfoByKey(key: WorkspaceTargetKey): BuildTargetInfo? = source.reader.findTargetInfo(source.partial, key)

  override fun allTargetInfos(): Sequence<BuildTargetInfo> = source.reader.scanAllTargetInfos(source.partial)

  override fun findTargetByKey(key: WorkspaceTargetKey): BuildTarget? = source.reader.findOrLoadTarget(source.partial, key)

  override fun allTargets(): Sequence<BuildTarget> = source.reader.scanAllTargets(source.partial)

  override fun <T : BuildTargetData> findTargetData(key: WorkspaceTargetKey, type: Class<T>): T? =
    source.reader.findTargetData(source.partial, key, type)
}
