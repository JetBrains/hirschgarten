package org.jetbrains.bazel.sync.workspace.snapshot

import com.dynatrace.hash4j.hashing.Hashing
import it.unimi.dsi.fastutil.longs.Long2ObjectMap
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.commons.BazelInfo
import org.jetbrains.bazel.commons.RepoMapping
import org.jetbrains.bazel.commons.getLocalRepositories
import org.jetbrains.bazel.sync.workspace.DefaultOutputLocationResolver
import org.jetbrains.bsp.protocol.BuildTarget
import org.jetbrains.bsp.protocol.declaredFiles
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.absolutePathString

@ApiStatus.Internal
@JvmInline
value class FileHash(val value: Long)

@ApiStatus.Internal
fun FileHash(path: Path): FileHash = FileHash(Hashing.xxh3_64().hashStream().putString(path.absolutePathString()).asLong)

@ApiStatus.Internal
interface FileToTargetMap {
  fun getTargetsByFile(path: Path): List<WorkspaceTargetKey>

  fun forEachMapping(action: (file: FileHash, targets: List<WorkspaceTargetKey>) -> Unit)

  // RC: this breaks immutability constrain of entire `WorkspaceSnapshot`
  // however for now it's needed, storage itself is not able to flush changes based on
  // snapshot diff, it's here for pure performance reason, we don't want to flush
  // entire snapshot each time we invoke bazel file listener
  fun addMapping(path: Path, targets: List<WorkspaceTargetKey>)
  fun removeMapping(path: Path)

  val size: Int

  companion object {
    val EMPTY: FileToTargetMap = object : FileToTargetMap {
      override fun getTargetsByFile(path: Path): List<WorkspaceTargetKey> = listOf()

      override fun forEachMapping(action: (file: FileHash, targets: List<WorkspaceTargetKey>) -> Unit) {}

      override fun addMapping(path: Path, targets: List<WorkspaceTargetKey>) {}

      override fun removeMapping(path: Path) {}

      override val size: Int
        get() = 0
    }
  }
}

@ApiStatus.Internal
class InMemoryFileToTargetMap internal constructor(
  private val hash2Targets: Long2ObjectMap<ArrayList<WorkspaceTargetKey>>,
) : FileToTargetMap {

  internal val delta: ConcurrentHashMap<Long, List<WorkspaceTargetKey>> = ConcurrentHashMap()

  override fun getTargetsByFile(path: Path): List<WorkspaceTargetKey> {
    val hash = FileHash(path).value
    return delta[hash] ?: hash2Targets.get(hash) ?: listOf()
  }

  override fun forEachMapping(action: (file: FileHash, targets: List<WorkspaceTargetKey>) -> Unit) {
    val delta = HashMap(delta)
    for (entry in hash2Targets.long2ObjectEntrySet()) {
      if (entry.longKey !in delta) {
        action(FileHash(entry.longKey), entry.value)
      }
    }
    for ((hash, targets) in delta) {
      if (targets.isNotEmpty()) {
        action(FileHash(hash), targets)
      }
    }
  }

  override fun addMapping(path: Path, targets: List<WorkspaceTargetKey>) {
    delta[FileHash(path).value] = ArrayList(targets)
  }

  override fun removeMapping(path: Path) {
    delta[FileHash(path).value] = listOf()
  }

  override val size: Int
    get() = hash2Targets.size

}

@ApiStatus.Internal
operator fun FileToTargetMap.get(path: Path): List<WorkspaceTargetKey> = getTargetsByFile(path)

@ApiStatus.Internal
class File2TargetMapBuilder(val bazelInfo: BazelInfo, val repoMapping: RepoMapping) {
  fun build(targets: Iterable<BuildTarget>): FileToTargetMap {
    val hash2Targets = Long2ObjectOpenHashMap<ArrayList<WorkspaceTargetKey>>()
    val resolver = DefaultOutputLocationResolver.createLocalWorkspaceOnly(bazelInfo, repoMapping)
    for (target in targets) {
      for (location in target.declaredFiles()) {
        val source = resolver.resolve(location, repoMapping.getLocalRepositories()) ?: continue
        hash2Targets.computeIfAbsent(FileHash(source).value) { ArrayList() }
          .add(target.key)
      }
    }
    return InMemoryFileToTargetMap(hash2Targets = hash2Targets)
  }
}
