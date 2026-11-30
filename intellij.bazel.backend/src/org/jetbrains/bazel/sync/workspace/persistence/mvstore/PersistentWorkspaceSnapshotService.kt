package org.jetbrains.bazel.sync.workspace.persistence.mvstore

import com.esotericsoftware.kryo.kryo5.io.ByteBufferInput
import com.esotericsoftware.kryo.kryo5.io.ByteBufferOutput
import com.intellij.configurationStore.SettingsSavingComponent
import com.intellij.diagnostic.rethrowControlFlowException
import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.getProjectDataPath
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap
import it.unimi.dsi.fastutil.ints.IntArrayList
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.commons.getLocalRepositories
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.sync.workspace.DefaultOutputLocationResolver
import org.jetbrains.bazel.sync.workspace.persistence.WorkspaceSnapshotService
import org.jetbrains.bazel.sync.workspace.persistence.WorkspaceSnapshotUpdater
import org.jetbrains.bazel.sync.workspace.persistence.WorkspaceTargetMap
import org.jetbrains.bazel.sync.workspace.snapshot.CommonWorkspaceSyncConfig
import org.jetbrains.bazel.sync.workspace.snapshot.ExecutableTargetsIndex
import org.jetbrains.bazel.sync.workspace.snapshot.ExecutableTargetsIndexBuilder
import org.jetbrains.bazel.sync.workspace.snapshot.FileToTargetMap
import org.jetbrains.bazel.sync.workspace.snapshot.InMemoryFileToTargetMap
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceSnapshot
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import org.jetbrains.bsp.protocol.BuildTarget
import org.jetbrains.bsp.protocol.declaredFiles
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.deleteIfExists
import kotlin.time.DurationUnit
import kotlin.time.measureTimedValue

// TODO: implement `CachesInvalidator`

/**
 * Lazy-loadeable [WorkspaceSnapshot] storage engine.
 *
 * Storage is one MVStore file (refered as `database`), split into two parts: lightweight `meta` entry (refered as `blob`)
 * and heavy target maps. Blob store lightweight data that is not worth to lazy load, it also carry schema manifest.
 * Target maps serve as partial storage for targets and related data, each target can be loaded depending on user needs.
 * A store of new targets writes a new database file and replaces the previous one with it, so the file holds exactly one snapshot.
 * [update] publishes the snapshot of the updater as it is, and does not write.
 * One writer coroutine stores the published snapshot later, and [save] stores it at once.
 * After the store of new targets, the writer publishes a second snapshot with the same content.
 * Lazy parts of this second snapshot read from the file, through [SnapshotSource], so the targets in memory become garbage.
 * A snapshot that still reads through a replaced file gives no targets.
 *
 * Storage engine is backed by Kryo binary serializer, optimized for minimal data duplication and overall speed.
 * It allows for easy and efficient serialization of arbitrary java/kotlin objects.
 *
 * Storage invalidation is based on closed-world assumption of serializable universe.
 * Each type that will appear inside serializable snapshot must be previously specified inside `WorkspaceTypeContributor`,
 * It allows storage engine to reason when to perform invalidation based on type universe and type definitions itself (mainly fields).
 * Besides that blob also carry global [SNAPSHOT_FORMAT_VERSION] which define compatibility
 * level of low-level kryo codecs and MVStore data types, each modification of those must be followed by [SNAPSHOT_FORMAT_VERSION] bump.
 *
 * At this point in time snapshot updates should be considered heavy and only done when absolutely necessary,
 * current implementation writes all targets each time an update gives new targets, regardless of snapshot changes.
 * Overall goal should be to make it only update targets that actually have changes.
 */
@ApiStatus.Internal
class PersistentWorkspaceSnapshotService(
  private val project: Project,
  private val coroutineScope: CoroutineScope,
) : WorkspaceSnapshotService, SettingsSavingComponent, Disposable {

  companion object {
    private val log = logger<PersistentWorkspaceSnapshotService>()
    private const val DB_FILE_NAME = "snapshot_db.data"
    private const val LEGACY_BLOB_FILE_NAME = "snapshot_blob.data"
  }

  private val commits = MutableStateFlow(WorkspaceSnapshot.EMPTY)
  private val kryo = SnapshotKryo(universe = SnapshotTypeUniverse.buildFromProject(project))
  private val storage = SnapshotStorage(dbFile = project.getProjectDataPath(DB_FILE_NAME), kryo = kryo)
  private val updateLock = Mutex()

  // guards every storage access and the storage close
  private val storeLock = Mutex()

  // last stored snapshot, guarded by storeLock
  private var stored: WorkspaceSnapshot? = null

  @Volatile
  private var closing = false

  override val snapshot: StateFlow<WorkspaceSnapshot> = commits.asStateFlow()

  private val initialLoad: Job = coroutineScope.launch {
    try {
      val (loaded, time) = measureTimedValue { storeLock.withLock { load() } }
      log.info("`WorkspaceSnapshot` initial load time: ${time.toString(DurationUnit.MILLISECONDS, 2)}")
      if (commits.compareAndSet(WorkspaceSnapshot.EMPTY, loaded)) {
        stored = loaded
      }
    }
    catch (e: Throwable) {
      rethrowControlFlowException(e)
      log.error("Error loading workspace snapshot", e)
    }
  }

  private val writer: Job = coroutineScope.launch {
    initialLoad.join()
    commits.collectLatest {
      try {
        persist()
      }
      catch (e: Throwable) {
        rethrowControlFlowException(e)
        // the snapshot stays published, the next update or save() stores again
        log.warn("Cannot store workspace snapshot", e)
      }
    }
  }

  override suspend fun currentSnapshot(): WorkspaceSnapshot {
    initialLoad.join()
    return commits.value
  }

  override suspend fun <R> update(updater: WorkspaceSnapshotUpdater<R>): Pair<WorkspaceSnapshot, R> {
    // an early updater must not derive from EMPTY
    initialLoad.join()
    return updateLock.withLock {
      val (newSnapshot, returnValue) = updater.update(commits.value)
      commits.value = newSnapshot
      newSnapshot to returnValue
    }
  }

  override suspend fun save() {
    persist()
  }

  private fun load(): WorkspaceSnapshot {
    if (closing) {
      return WorkspaceSnapshot.EMPTY
    }
    try {
      project.getProjectDataPath(LEGACY_BLOB_FILE_NAME).deleteIfExists()
    }
    catch (e: IOException) {
      log.warn("Cannot delete $LEGACY_BLOB_FILE_NAME", e)
    }

    val reader = storage.open() ?: return WorkspaceSnapshot.EMPTY
    val partial = reader.readMeta()?.let { decodeBlob(it) } ?: return WorkspaceSnapshot.EMPTY
    return WorkspaceSnapshot(
      targets = WorkspaceTargetMap.EMPTY,
      workspaceName = partial.workspaceName,
      configurations = partial.configurations,
      targetGraph = partial.targetGraph,
      fileToTarget = FileToTargetMap.EMPTY,
      executableTargets = ExecutableTargetsIndex.EMPTY,
      syncConfigs = partial.syncConfigs,
      repoMapping = partial.repoMapping,
      bazelInfo = partial.bazelInfo,
      metadata = partial.metadata,
    ).withSource(SnapshotSource(partial = partial, reader = reader))
  }

  private suspend fun persist() {
    withContext(Dispatchers.IO) {
      storeLock.withLock {
        val snapshot = commits.value
        if (closing || snapshot === WorkspaceSnapshot.EMPTY) {
          return@withLock
        }
        val source = snapshot.source()
        when {
          source == null -> {
            val (fileBackedSnapshot, time) = measureTimedValue {
              val newSource = storeTargets(snapshot)
              // file map of the store comes from the targets, so add the changes that the snapshot got in memory
              newSource.flush()
              storage.tryCommit()
              snapshot.withSource(newSource)
            }
            log.info("`WorkspaceSnapshot` store time: ${time.toString(DurationUnit.MILLISECONDS, 2)}")
            if (commits.compareAndSet(snapshot, fileBackedSnapshot)) {
              stored = fileBackedSnapshot
            }
          }

          // newer store replaced file of this snapshot
          !source.reader.isValid() -> {}

          // trying to save the same store as before, just flush
          snapshot === stored -> {
            source.flush()
            storage.tryCommit()
          }

          // trying to save MVStore backed snapshot, save just blob part
          else -> {
            storeBlob(snapshot, source)
            stored = snapshot
          }
        }
      }
    }
  }

  private fun storeBlob(snapshot: WorkspaceSnapshot, source: SnapshotSource) {
    val partial = partialOf(snapshot, keyId2Target = source.partial.keyId2Target, labelId2Label = source.partial.labelId2Label)
    source.flush()
    source.reader.writeMeta(encodeBlob(partial))
    storage.tryCommit()
  }

  // TODO: maybe some background progress for this thing?
  private suspend fun storeTargets(snapshot: WorkspaceSnapshot): SnapshotSource {
    val allTargets = snapshot.targets.allTargets().toList()

    val writer = storage.createNext()
    val partial: PersistentWorkspaceSnapshot
    val reader: SnapshotReader
    try {
      partial = writeSnapshot(snapshot = snapshot, allTargets = allTargets, writer = writer)
      reader = storage.publishNext()
    }
    catch (e: Throwable) {
      // published file still holds the previous snapshot
      storage.discardNext()
      throw e
    }
    log.info("`WorkspaceSnapshot` stored (${allTargets.size} targets)")
    val memoryDelta = (snapshot.fileToTarget as? InMemoryFileToTargetMap)?.delta
    return SnapshotSource(partial = partial, reader = reader, delta = memoryDelta ?: ConcurrentHashMap(), keepDelta = memoryDelta != null)
  }

  private fun partialOf(
    snapshot: WorkspaceSnapshot,
    keyId2Target: Int2ObjectBiMap<WorkspaceTargetKey>,
    labelId2Label: Int2ObjectBiMap<Label>,
  ): PersistentWorkspaceSnapshot =
    PersistentWorkspaceSnapshot(
      // copies
      workspaceName = snapshot.workspaceName,
      configurations = snapshot.configurations,
      targetGraph = snapshot.targetGraph,
      syncConfigs = snapshot.syncConfigs,
      repoMapping = snapshot.repoMapping,
      bazelInfo = snapshot.bazelInfo,
      metadata = snapshot.metadata,

      // extras
      keyId2Target = keyId2Target,
      labelId2Label = labelId2Label,
    )

  private suspend fun writeSnapshot(
    snapshot: WorkspaceSnapshot,
    allTargets: List<BuildTarget>,
    writer: SnapshotReader,
  ): PersistentWorkspaceSnapshot {
    val keyId2Target = Int2ObjectBiMap<WorkspaceTargetKey>()
    val labelId2Label = Int2ObjectBiMap<Label>()
    val hash2KeyIds = Long2ObjectOpenHashMap<IntArrayList>()
    val targetsToSave = ArrayList<WorkspaceTargetToSave>(allTargets.size)
    var nextKeyId = 1
    var nextLabelId = 1
    // index only the declared files of the local workspace
    val resolver = DefaultOutputLocationResolver.createLocalWorkspaceOnly(snapshot.bazelInfo, snapshot.repoMapping)
    val localRepositories = snapshot.repoMapping.getLocalRepositories()
    for (raw in allTargets) {
      // setup global key/label IDs
      val key = raw.key
      val keyId = nextKeyId++
      keyId2Target[keyId] = key

      // keep labelId2Label bijective to correctly handle duplicated labels
      if (labelId2Label.getReverseOrDefault(key.label, -1) < 0) {
        labelId2Label[nextLabelId++] = key.label
      }

      // prepare saved target
      targetsToSave += WorkspaceTargetToSave(keyId = keyId, target = raw)

      raw.declaredFiles()
        .mapNotNull { resolver.resolve(it, localRepositories) }
        .forEach { file -> hash2KeyIds.computeIfAbsent(hashFilePath(file)) { IntArrayList() }.add(keyId) }
    }

    // targets are serialized in parallel on Dispatchers.Default, then appended
    // by this coroutine in keyId order
    writer.saveTargets(targets = targetsToSave)
    writer.saveFileToTargetMap(map = hash2KeyIds)
    saveExecutableTargetIndex(
      snapshot = snapshot,
      allTargets = allTargets,
      labelId2Label = labelId2Label,
      writer = writer,
      lastLabelId = nextLabelId,
    )

    val partial = partialOf(snapshot = snapshot, keyId2Target = keyId2Target, labelId2Label = labelId2Label)
    // the publish commits the blob together with the targets
    writer.writeMeta(encodeBlob(partial))
    return partial
  }

  private fun saveExecutableTargetIndex(
    snapshot: WorkspaceSnapshot,
    allTargets: List<BuildTarget>,
    labelId2Label: Int2ObjectBiMap<Label>,
    writer: SnapshotReader,
    lastLabelId: Int,
  ) {
    // executable index is derived data: recompute from the targets being stored, persist as keyIds
    val importDepth = snapshot.syncConfigs.filterIsInstance<CommonWorkspaceSyncConfig>().firstOrNull()?.importDepth ?: -1
    val hash2ExecutableKeys = ExecutableTargetsIndexBuilder.buildExecutableTargetsIndex(
      targetGraph = snapshot.targetGraph,
      importDepth = importDepth,
      targets = allTargets,
    )
    val map = Int2ObjectOpenHashMap<IntArrayList>()
    var nextLabelId = lastLabelId
    for ((label, executables) in hash2ExecutableKeys) {
      // label might contain macro/generator name which isn't present in `labelId2Label` so add it right now
      var labelId = labelId2Label.getReverseOrDefault(label, -1)
      if (labelId < 0) {
        labelId = nextLabelId++
        labelId2Label[labelId] = label
      }
      val executableList = map.computeIfAbsent(labelId) { IntArrayList() }
      for (executable in executables) {
        val executableId = labelId2Label.getReverseOrDefault(executable, -1)
        if (executableId < 0) {
          continue
        }
        executableList.add(executableId)
      }
    }
    writer.saveExecutableTargets(map)
  }

  private fun decodeBlob(blob: ByteArray): PersistentWorkspaceSnapshot? {
    val input = ByteBufferInput(ByteBuffer.wrap(blob))

    val formatVersion = input.readInt()
    if (formatVersion != SNAPSHOT_FORMAT_VERSION) {
      return null
    }

    val fingerprintLength = input.readInt()
    val fingerprint = input.readBytes(fingerprintLength)
    val fingerprintMatches = kryo.manifest.fingerprint().contentEquals(fingerprint)

    val manifest = SnapshotManifest.readFrom(input)
    if (!fingerprintMatches) {
      log.info("Tried loading mismatched workspace snapshot, changes ${manifest.describeChangesAgainst(kryo.manifest)}")
      return null
    }

    return kryo.pool.use { kryo -> kryo.readObject(input, PersistentWorkspaceSnapshot::class.java) }
  }

  private fun encodeBlob(partial: PersistentWorkspaceSnapshot): ByteArray {
    val output = ByteBufferOutput(DEFAULT_BUFFER_SIZE, -1)

    // format version
    output.writeInt(SNAPSHOT_FORMAT_VERSION)

    // fingerprint
    val fingerprint = kryo.manifest.fingerprint()
    output.writeInt(fingerprint.size)
    output.writeBytes(fingerprint)

    // manifest itself
    kryo.manifest.writeTo(output)

    // last snapshot payload
    kryo.pool.use { kryo -> kryo.writeObject(output, partial) }

    return output.toBytes()
  }

  override fun dispose() {
    closing = true
    writer.cancel()
    // cancellation does not wait for a store in progress, so wait for it here.
    // close() must be synchronous, a reopened project cannot open the database while this store holds it
    runBlocking {
      storeLock.withLock {
        storage.close()
      }
    }
  }
}
