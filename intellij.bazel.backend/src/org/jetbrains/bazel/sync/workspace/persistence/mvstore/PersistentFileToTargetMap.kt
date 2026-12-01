package org.jetbrains.bazel.sync.workspace.persistence.mvstore

import org.jetbrains.bazel.sync.workspace.snapshot.FileHash
import org.jetbrains.bazel.sync.workspace.snapshot.FileToTargetMap
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import java.nio.file.Path

internal class PersistentFileToTargetMap(val source: SnapshotSource) : FileToTargetMap {
  override fun getTargetsByFile(path: Path): List<WorkspaceTargetKey> =
    source.delta[FileHash(path).value]
    ?: source.reader.findTargetsByFile(source.partial, path).toList()

  override fun forEachMapping(action: (file: FileHash, targets: List<WorkspaceTargetKey>) -> Unit) {
    val delta = HashMap(source.delta)
    source.reader.forEachFileMapping(source.partial) { hash, targets ->
      if (hash !in delta) {
        action(FileHash(hash), targets)
      }
    }
    for ((hash, targets) in delta) {
      if (targets.isNotEmpty()) {
        action(FileHash(hash), targets)
      }
    }
  }

  override fun addMapping(path: Path, targets: List<WorkspaceTargetKey>) {
    source.delta[FileHash(path).value] = targets
  }

  override fun removeMapping(path: Path) {
    source.delta[FileHash(path).value] = listOf()
  }

  // stats-only, small pending deltas are not counted
  override val size: Int
    get() = source.reader.fileCount()
}
