package org.jetbrains.bazel.sync.workspace.persistence.mvstore

import it.unimi.dsi.fastutil.ints.IntArrayList
import org.jetbrains.bazel.sync.workspace.snapshot.FileToTargetMap
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceSnapshot
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import java.util.concurrent.ConcurrentHashMap

/**
 * Snapshot file that the lazy parts of a published [WorkspaceSnapshot] read from.
 * A copy of a published snapshot shares the source of the original.
 */
internal class SnapshotSource(
  val partial: PersistentWorkspaceSnapshot,
  val reader: SnapshotReader,

  /**
   * Live changes to [FileToTargetMap] performed using [FileToTargetMap.addMapping] and [FileToTargetMap.removeMapping],
   * are accumulated into [delta] map in order to prevent full rebuilds on entire [FileToTargetMap] on each small change.
   * This was mainly done to prevent full snapshot saves even on smallest changes performed by bazel file listener.
   * The snapshot that was written to the file shares this map, so a change to that snapshot is not lost.
   */
  val delta: ConcurrentHashMap<Long, List<WorkspaceTargetKey>> = ConcurrentHashMap(),
  private val keepDelta: Boolean = false,
) {

  /**
   * Writes [delta] into the file map of [reader]. Removes the written changes from [delta], unless [keepDelta] is true.
   */
  fun flush() {
    for ((hash, keys) in delta) {
      val keyIds = partial.keyId2Target.convertToStableIds(keys)
      if (keyIds.isEmpty) {
        reader.removeFileMapping(hash)
      }
      else {
        reader.putFileMapping(hash, keyIds)
      }
      if (!keepDelta) {
        delta.remove(hash, keys)
      }
    }
  }
}

internal fun Int2ObjectBiMap<WorkspaceTargetKey>.convertToStableIds(keys: List<WorkspaceTargetKey>): IntArrayList {
  val keyIds = IntArrayList(keys.size)
  for (key in keys) {
    val keyId = getReverseOrDefault(key, -1)
    if (keyId > 0) {
      keyIds.add(keyId)
    }
  }
  return keyIds
}

internal fun WorkspaceSnapshot.source(): SnapshotSource? = (targets as? PersistentWorkspaceTargetMap)?.source

internal fun WorkspaceSnapshot.withSource(source: SnapshotSource): WorkspaceSnapshot =
  copy(
    targets = PersistentWorkspaceTargetMap(source),
    fileToTarget = PersistentFileToTargetMap(source),
    executableTargets = PersistentExecutableTargetsIndex(source),
  )
