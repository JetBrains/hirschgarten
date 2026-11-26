package org.jetbrains.bazel.sync.workspace.persistence.mvstore

import com.dynatrace.hash4j.hashing.Hashing
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.sync.workspace.snapshot.FileToTargetMap
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import java.nio.file.Path
import kotlin.io.path.absolutePathString

internal class PersistentFileToTargetMap(val source: SnapshotSource) : FileToTargetMap {
  override fun getTargetsByFile(path: Path): List<WorkspaceTargetKey> =
    source.delta[hashFilePath(path)]
    ?: source.reader.findTargetsByFile(source.partial, path).toList()

  override fun addMapping(path: Path, targets: List<WorkspaceTargetKey>) {
    source.delta[hashFilePath(path)] = targets
  }

  override fun removeMapping(path: Path) {
    source.delta[hashFilePath(path)] = listOf()
  }

  // stats-only, small pending deltas are not counted
  override val size: Int
    get() = source.reader.fileCount()
}

@ApiStatus.Internal
fun hashFilePath(path: Path): Long = Hashing.xxh3_64().hashStream().putString(path.absolutePathString()).asLong
