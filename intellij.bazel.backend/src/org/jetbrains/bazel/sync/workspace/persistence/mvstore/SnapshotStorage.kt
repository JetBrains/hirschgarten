package org.jetbrains.bazel.sync.workspace.persistence.mvstore

import com.esotericsoftware.kryo.kryo5.Kryo
import com.esotericsoftware.kryo.kryo5.io.ByteBufferInput
import com.esotericsoftware.kryo.kryo5.io.Output
import com.esotericsoftware.kryo.kryo5.util.Pool
import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.intellij.diagnostic.rethrowControlFlowException
import com.intellij.openapi.diagnostic.logger
import com.intellij.util.SlowOperations
import com.intellij.util.io.CorruptedException
import it.unimi.dsi.fastutil.ints.Int2ObjectMap
import it.unimi.dsi.fastutil.ints.IntArrayList
import it.unimi.dsi.fastutil.ints.IntList
import it.unimi.dsi.fastutil.longs.Long2ObjectMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import org.h2.mvstore.MVMap
import org.h2.mvstore.MVStore
import org.h2.mvstore.type.ByteArrayDataType
import org.h2.mvstore.type.DataType
import org.h2.mvstore.type.IntegerDataType
import org.h2.mvstore.type.LongDataType
import org.h2.mvstore.type.StringDataType
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.annotations.VisibleForTesting
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.sync.workspace.snapshot.FileHash
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import org.jetbrains.bsp.protocol.BuildTarget
import org.jetbrains.bsp.protocol.BuildTargetData
import org.jetbrains.bsp.protocol.BuildTargetInfo
import org.jetbrains.bsp.protocol.data
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Arrays
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.moveTo
import kotlin.io.path.name

private const val INITIAL_VALUE_BUFFER_SIZE = 8 * 1024
private const val ENCODE_CHUNK_SIZE = 256
private const val META_KEY = 0

private const val ID_2_PARTIAL_TARGET_TABLE = "id2PartialTarget"
private const val ID_2_TARGET_CONTENT_TABLE = "id2TargetContent"
private const val ID_2_TARGET_DATA_TABLE = "id2TargetData"
private const val FILE_2_KEY_IDS_TABLE = "file2KeyIds"
private const val EXECUTABLES_TABLE = "executables"
private const val STRINGS_TABLE = "strings"
private const val REFS_TABLE = "refs"
private const val META_TABLE = "meta"

private val TABLE_NAMES = listOf(
  ID_2_PARTIAL_TARGET_TABLE,
  ID_2_TARGET_CONTENT_TABLE,
  ID_2_TARGET_DATA_TABLE,
  FILE_2_KEY_IDS_TABLE,
  EXECUTABLES_TABLE,
  STRINGS_TABLE,
  REFS_TABLE,
  META_TABLE,
)

// limit frame encoder threads to avoid lock contention on kryo instance pool
private val ENCODE_DISPATCHER = Dispatchers.IO.limitedParallelism(KRYO_POOL_INSTANCES)

private val KRYO_OUTPUT_POOL: Pool<Output> =
  object : Pool<Output>(/* threadSafe = */ true, /* softReferences = */ false, /* maximumCapacity = */ 16) {
    override fun create(): Output = Output(INITIAL_VALUE_BUFFER_SIZE, -1)
  }

/**
 * Storage is one MVStore file that holds exactly one snapshot.
 * [SnapshotReader] gives the maps of the file, which together are used to reconstruct the original [BuildTarget],
 * or only its [BuildTargetInfo].
 *
 * A store does not change the targets of the file in place. [createNext] gives a writer on a temporary file,
 * and [publishNext] replaces the file with the temporary one.
 * The previous file stays intact until that move, as the fallback for a failed or cancelled store.
 * The move closes the previous [SnapshotReader], which then gives empty results.
 *
 * Storage maps are keyed by stable target integer ID, those IDs are calculated on each storage save from scratch
 * and saved to the `meta` entry, that allow for relatively fast traversals and insertions.
 * Used maps work in "single writer" mode, that means we can access underlying B-Tree in faster way using [MVMap.append],
 * also for even bigger speedup we're always sorting keys before insertion to allow MVStore to predictibly write pages.
 *
 * Storage uses [ValueFrame] to store actual object payloads,
 * this allows for simple copies of map values (very important for future incremental storage updates),
 * also is means easy parallel deserialization/serialization of underlying data which again improve write/read
 * speeds - most impact for current monolithic updates.
 *
 * Some custom Kryo serializers use global string table (only for selected types) to avoid duplication enormous amount of data,
 * for ultimate case it caused near double reduction ~110mb -> ~60mb in on disk database size, and overall read/write speed improvements
 * for full materializations.
 * The global ref table applies the same idea to objects of any type, e.g. output locations.
 * Each ref value frame keeps the type of the object.
 */
@ApiStatus.Internal
class SnapshotStorage(
  private val dbFile: Path,
  internal val kryo: SnapshotKryo,
) {
  companion object {
    private val log = logger<SnapshotStorage>()
  }

  private val nextFile = dbFile.resolveSibling("${dbFile.name}.tmp")

  private var current: SnapshotReader? = null
  private var next: SnapshotReader? = null

  internal val allBuildTargetIds: IntList = kryo.universe.registrations
    .filter { !it.type.isInterface && BuildTargetData::class.java.isAssignableFrom(it.type) }
    .map { it.registrationId }
    .sorted()
    .let { IntArrayList(it) }

  fun open(): SnapshotReader? {
    if (!dbFile.exists()) {
      return null
    }
    var store: MVStore? = null
    try {
      store = openMvStore(log, dbFile)
      // createReader() creates a missing table as an empty one, and such a file gives a snapshot that cannot decode its targets
      val missingTables = TABLE_NAMES.filterNot(store::hasMap)
      if (missingTables.isNotEmpty()) {
        log.warn("Snapshot storage has no tables $missingTables")
        store.closeImmediately()
        return null
      }
      return createReader(store).also { current = it }
    }
    catch (e: Exception) {
      rethrowControlFlowException(e)
      // the next publish replaces the file
      log.warn("Cannot open snapshot storage", e)
      store?.closeImmediately()
      return null
    }
  }

  /**
   * Returns writer of a new temporary file. [publishNext] makes this file the published one
   */
  fun createNext(): SnapshotReader {
    // interrupted store can leave the temporary file
    discardNext()
    return createReader(openMvStore(log, nextFile)).also { next = it }
  }

  fun discardNext() {
    next?.store?.closeImmediately()
    next = null
    try {
      nextFile.deleteIfExists()
    }
    catch (e: IOException) {
      log.warn("Cannot delete $nextFile", e)
    }
  }

  /**
   * Replaces published file with file of [createNext], and returns reader of the new file.
   * Reader of the previous file gives empty results after this call.
   */
  fun publishNext(): SnapshotReader {
    val writer = checkNotNull(next) { "No snapshot to publish" }
    writer.store.commit()
    writer.store.close()
    next = null
    current?.store?.closeImmediately()
    current = null
    try {
      nextFile.moveTo(dbFile, StandardCopyOption.ATOMIC_MOVE)
    }
    catch (_: AtomicMoveNotSupportedException) {
      nextFile.moveTo(target = dbFile, overwrite = true)
    }
    return createReader(openMvStore(log, dbFile)).also { current = it }
  }

  private fun createReader(store: MVStore): SnapshotReader =
    SnapshotReader(
      storage = this,
      store = store,
      id2PartialTarget = openFrameMap(store, ID_2_PARTIAL_TARGET_TABLE, IntegerDataType.INSTANCE),
      id2TargetContent = openFrameMap(store, ID_2_TARGET_CONTENT_TABLE, IntegerDataType.INSTANCE),
      id2TargetData = openFrameMap(store, ID_2_TARGET_DATA_TABLE, LongDataType.INSTANCE),
      file2KeyIds = openMap(store, FILE_2_KEY_IDS_TABLE, LongDataType.INSTANCE, IntListDataType),
      executables = openMap(store, EXECUTABLES_TABLE, IntegerDataType.INSTANCE, IntListDataType),
      strings = openMap(store, STRINGS_TABLE, IntegerDataType.INSTANCE, StringDataType.INSTANCE),
      refs = openFrameMap(store, REFS_TABLE, IntegerDataType.INSTANCE),
      meta = openMap(store, META_TABLE, IntegerDataType.INSTANCE, ByteArrayDataType.INSTANCE),
    )

  /**
   * Commits changes that were made in place to the published file.
   */
  fun tryCommit() {
    val store = current?.store ?: return
    if (store.hasUnsavedChanges()) {
      store.tryCommit()
    }
  }

  fun close() {
    discardNext()
    val store = current?.store ?: return
    current = null
    try {
      store.close()
    }
    catch (e: Throwable) {
      log.warn("MVStore close failed, closing immediately", e)
      store.closeImmediately()
    }
  }

  internal fun encodeFrame(
    kryo: Kryo,
    output: Output,
    value: Any,
    stringTable: StringTableWriter? = null,
    refTable: RefTableWriter? = null,
  ): ValueFrame {
    try {
      output.reset()
      // cleared by kryo's auto-reset after the top-level write
      if (stringTable != null) {
        kryo.graphContext.put(STRING_TABLE_WRITE_KEY, stringTable)
      }
      if (refTable != null) {
        kryo.graphContext.put(REF_TABLE_WRITE_KEY, refTable)
      }
      kryo.writeClassAndObject(output, value)
      return ValueFrame.Present(SNAPSHOT_FORMAT_VERSION, output.toBytes())
    }
    catch (e: Throwable) {
      log.error("Error serializing snapshot value", e)
      return ValueFrame.Error
    }
  }

  internal fun <T> decodeFrame(
    frame: ValueFrame,
    type: Class<T>,
    stringTable: StringTableReader? = null,
    refTable: RefTableReader? = null,
  ): T {
    if (frame !is ValueFrame.Present) {
      throw CorruptedException("${type} frame corrupted")
    }
    if (frame.version != SNAPSHOT_FORMAT_VERSION) {
      // this is illegal state, MVStore database is guarded by on-disk blob
      throw CorruptedException("${type} frame version mismatch")
    }
    val obj = try {
      val input = ByteBufferInput(ByteBuffer.wrap(frame.payload))
      // a nested decode of a ref value obtains another kryo, the pool creates one when it is empty
      kryo.valuePool.use { k ->
        // cleared by kryo's auto-reset after the top-level read
        if (stringTable != null) {
          k.graphContext.put(STRING_TABLE_READ_KEY, stringTable)
        }
        if (refTable != null) {
          k.graphContext.put(REF_TABLE_READ_KEY, refTable)
        }
        k.readClassAndObject(input)
      }
    }
    catch (e: Throwable) {
      throw CorruptedException("Frame decode error", e)
    }
    // frames are encoded from non-null values only
    if (!type.isInstance(obj)) {
      throw CorruptedException("${type} frame holds ${obj?.javaClass}")
    }
    return type.cast(obj)
  }

  private fun <K> openFrameMap(store: MVStore, name: String, keyType: DataType<K>): MVMap<K, ValueFrame> {
    val builder = MVMap.Builder<K, ValueFrame>()
    builder.setKeyType(keyType)
    builder.setValueType(createFrameDataType())
    builder.singleWriter()
    return store.openMap(name, builder)
  }

  private fun <K, V> openMap(store: MVStore, name: String, keyType: DataType<K>, valueType: DataType<V>): MVMap<K, V> {
    val builder = MVMap.Builder<K, V>()
    builder.setKeyType(keyType)
    builder.setValueType(valueType)
    builder.singleWriter()
    return store.openMap(name, builder)
  }
}

@ApiStatus.Internal
class SnapshotReader internal constructor(
  private val storage: SnapshotStorage,
  internal val store: MVStore,
  private val id2PartialTarget: MVMap<Int, ValueFrame>,
  private val id2TargetContent: MVMap<Int, ValueFrame>,

  // key: (keyId, buildTargetId) packed into long
  private val id2TargetData: MVMap<Long, ValueFrame>,
  private val file2KeyIds: MVMap<Long, IntArrayList>,
  private val executables: MVMap<Int, IntArrayList>,
  private val strings: MVMap<Int, String>,
  private val refs: MVMap<Int, ValueFrame>,
  private val meta: MVMap<Int, ByteArray>,
) {
  companion object {
    private val logger = logger<SnapshotReader>()
  }

  private val fullTargetCache: Cache<WorkspaceTargetKey, BuildTarget?> = Caffeine.newBuilder()
    .weakValues() // TODO: check if cleaning cache after sync is better
    .build()

  // global string table of the file, currently used for efficient serialization
  // of paths and labels, which are very likely to duplicate across isolated targets
  // inside spread maps, due to MVStore `DataType` serialization separation (`ValueFrame`),
  // we can access this table on the fly while reading/writing objects
  private val stringTable = StringTableReader(strings)

  // global object table of the file, same idea as the string table but for objects of any type
  private val refTable: RefTableReader = RefTableReader(refs) { frame -> decodeValue(frame, Any::class.java) }

  // false after the storage closes the file, on a publish of the next snapshot or on the storage close
  internal fun isValid(): Boolean = !id2PartialTarget.isClosed

  // publish can close backing file in the middle of a read, such read gives empty result
  private inline fun <T> read(empty: T, block: () -> T): T {
    if (!isValid()) {
      return empty
    }
    try {
      return block()
    }
    catch (e: Exception) {
      rethrowControlFlowException(e)
      if (isValid()) {
        throw e
      }

      logger.error("Tried reading closed snapshot. Are you holding snapshot longer than needed?", e)
      return empty
    }
  }

  fun readMeta(): ByteArray? = read(empty = null) { meta[META_KEY] }

  fun writeMeta(bytes: ByteArray) {
    meta[META_KEY] = bytes
  }

  private fun <T> decodeValue(frame: ValueFrame, type: Class<T>): T = storage.decodeFrame(frame, type, stringTable, refTable)

  private fun decodeInfo(key: WorkspaceTargetKey, frame: ValueFrame): BuildTargetInfo {
    val partial = decodeValue(frame, PartialWorkspaceTarget::class.java)
    return BuildTargetInfo(
      key = key,
      kind = partial.kind,
      generatorName = partial.generatorName,
      isTestOnly = partial.isTestOnly,
      tags = partial.tags,
      workspaceName = partial.workspaceName,
    )
  }

  private inline fun composeTarget(
    info: BuildTargetInfo,
    contentFrame: ValueFrame,
    // invoked in ascending typeId order, so the bulk scan may back this with a forward-only cursor over the packed-key map
    dataFrameForType: (typeId: Int) -> ValueFrame?,
  ): BuildTarget {
    val content = decodeValue(contentFrame, WorkspaceTargetContent::class.java)
    val typeIds = storage.allBuildTargetIds
    val data = ArrayList<BuildTargetData>()
    for (n in typeIds.indices) {
      // a target has frames only for the data types it holds
      val frame = dataFrameForType(typeIds.getInt(n)) ?: continue
      data += decodeValue(frame, BuildTargetData::class.java)
    }
    return BuildTarget(
      info = info,
      dependencies = content.dependencies,
      sources = content.sources,
      resources = content.resources,
      data = data,
    )
  }

  private fun loadTarget(partialSnapshot: PersistentWorkspaceSnapshot, key: WorkspaceTargetKey): BuildTarget? {
    val keyId = partialSnapshot.keyId2Target.getReverseOrDefault(key, -1)
    if (keyId < 0) {
      // TODO: assert
      return null
    }
    val partialFrame = id2PartialTarget[keyId] ?: return null
    val contentFrame = id2TargetContent[keyId] ?: return null
    return composeTarget(decodeInfo(key, partialFrame), contentFrame) { typeId -> id2TargetData[BuildTargetPack.pack(keyId, typeId)] }
  }

  fun findTargetInfo(partialSnapshot: PersistentWorkspaceSnapshot, key: WorkspaceTargetKey): BuildTargetInfo? =
    read(empty = null) {
      fullTargetCache.getIfPresent(key)?.let { return it.info }
      val keyId = partialSnapshot.keyId2Target.getReverseOrDefault(key, -1)
      if (keyId < 0) {
        return null
      }
      val partialFrame = id2PartialTarget[keyId] ?: return null
      decodeInfo(key, partialFrame)
    }

  fun scanAllTargetInfos(partialSnapshot: PersistentWorkspaceSnapshot): Sequence<BuildTargetInfo> = sequence {
    read(empty = Unit) {
      for ((keyId, partialFrame) in id2PartialTarget.entries) {
        val key = partialSnapshot.keyId2Target.get(keyId) ?: continue
        yield(decodeInfo(key, partialFrame))
      }
    }
  }

  fun findOrLoadTarget(partialSnapshot: PersistentWorkspaceSnapshot, key: WorkspaceTargetKey): BuildTarget? {
    SlowOperations.assertSlowOperationsAreAllowed()
    return read(empty = null) { fullTargetCache.get(key) { loadTarget(partialSnapshot, it) } }
  }

  fun scanAllTargets(partialSnapshot: PersistentWorkspaceSnapshot): Sequence<BuildTarget> = sequence {
    SlowOperations.assertSlowOperationsAreAllowed()
    read(empty = Unit) {
      val contentCursor = PeekingEntryCursor(id2TargetContent) { it.toLong() }
      val dataCursor = PeekingEntryCursor(id2TargetData) { it }

      for ((keyId, partialFrame) in id2PartialTarget.entries) {
        val key = partialSnapshot.keyId2Target.get(keyId) ?: continue
        val contentFrame = contentCursor.advanceTo(keyId.toLong()) ?: continue

        // composeTarget requests typeIds ascending and keyIds ascend across iterations, so the
        // packed keys form one ascending pass over the data map, stale rows of skipped keyIds are
        // discarded raw by the next advanceTo
        val target = composeTarget(decodeInfo(key, partialFrame), contentFrame) { typeId ->
          dataCursor.advanceTo(BuildTargetPack.pack(keyId, typeId))
        }
        yield(target)
      }
    }
  }

  fun <T : BuildTargetData> findTargetData(partialSnapshot: PersistentWorkspaceSnapshot, key: WorkspaceTargetKey, type: Class<T>): T? {
    SlowOperations.assertSlowOperationsAreAllowed()
    return read(empty = null) {
      fullTargetCache.getIfPresent(key)?.let { return it.data(type) }
      val keyId = partialSnapshot.keyId2Target.getReverseOrDefault(key, -1)
      if (keyId < 0) {
        return null
      }
      val typeId = storage.kryo.universe.type2Id.getOrDefault(type, -1)
      if (typeId < 0) {
        // TODO: assert
        return null
      }
      val frame = id2TargetData[BuildTargetPack.pack(keyId, typeId)] ?: return null
      type.cast(decodeValue(frame, BuildTargetData::class.java))
    }
  }

  @VisibleForTesting
  fun saveTarget(target: WorkspaceTargetToSave) {
    val encoded = storage.kryo.valuePool.use { kryo -> KRYO_OUTPUT_POOL.use { output -> encodeTarget(target, kryo, output) } }
    appendTarget(encoded)
  }

  suspend fun saveTargets(targets: List<WorkspaceTargetToSave>) {
    val stringTable = StringTableWriter()
    val refTable = RefTableWriter()
    val encodedChunks = encodeInChunks(targets) { kryo, output, target -> encodeTarget(target, kryo, output, stringTable, refTable) }
    for (chunk in encodedChunks) {
      for (target in chunk) {
        appendTarget(target)
      }
    }

    // ref values are encoded without the ref table, so a ref inside a ref value is written inline
    val encodedRefs =
      encodeInChunks(refTable.sortedEntries()) { kryo, output, (id, ref) -> id to storage.encodeFrame(kryo, output, ref, stringTable) }
    for (chunk in encodedRefs) {
      for ((id, ref) in chunk) {
        refs.append(id, ref)
      }
    }

    // persisted in the same commit as the frames that reference it,
    // written last because the ref values can add strings
    for ((id, value) in stringTable.sortedEntries()) {
      strings.append(id, value)
    }

    fullTargetCache.invalidateAll()
  }

  // result chunks keep the order of `items`
  private suspend fun <T, R> encodeInChunks(items: List<T>, encode: (kryo: Kryo, output: Output, item: T) -> R): List<List<R>> =
    withContext(ENCODE_DISPATCHER) {
      items.chunked(ENCODE_CHUNK_SIZE)
        .map { chunk ->
          async {
            // use single kryo for batch to avoid pool lock contention
            storage.kryo.valuePool.use { kryo ->
              KRYO_OUTPUT_POOL.use { output ->
                chunk.map { encode(kryo, output, it) }
              }
            }
          }
        }
        .awaitAll()
    }

  private fun encodeTarget(
    target: WorkspaceTargetToSave,
    kryo: Kryo,
    output: Output,
    stringTable: StringTableWriter? = null,
    refTable: RefTableWriter? = null,
  ): EncodedWorkspaceTarget {
    val raw = target.target

    val partialTarget = PartialWorkspaceTarget(
      kind = raw.kind,
      generatorName = raw.generatorName,
      isTestOnly = raw.isTestOnly,
      tags = raw.tags,
      workspaceName = raw.workspaceName,
    )
    val content = WorkspaceTargetContent(
      dependencies = raw.dependencies,
      sources = raw.sources,
      resources = raw.resources,
    )

    // packed keys must stay ascending for append, sort by data id within the target
    val sortedData = raw.data.map { data ->
      val dataId = storage.kryo.universe.type2Id.getOrDefault(data.javaClass, -1)
      if (dataId < 0) {
        error("Unrecognized `${BuildTargetData::class}` type `${data::class}`")
      }
      else {
        dataId to data
      }
    }.sortedBy { it.first }

    return EncodedWorkspaceTarget(
      keyId = target.keyId,
      partialFrame = storage.encodeFrame(kryo, output, partialTarget, stringTable, refTable),
      contentFrame = storage.encodeFrame(kryo, output, content, stringTable, refTable),
      dataFrames = sortedData.map { (dataId, data) -> dataId to storage.encodeFrame(kryo, output, data, stringTable, refTable) },
    )
  }

  // the single-writer: appends only, must stay on one thread
  private fun appendTarget(encoded: EncodedWorkspaceTarget) {
    val keyId = encoded.keyId
    id2PartialTarget.append(keyId, encoded.partialFrame)
    id2TargetContent.append(keyId, encoded.contentFrame)
    for ((dataId, frame) in encoded.dataFrames) {
      id2TargetData.append(BuildTargetPack.pack(keyId, dataId), frame)
    }
  }

  // <path hash> -> <list of key IDs>
  fun saveFileToTargetMap(map: Long2ObjectMap<IntArrayList>) {
    val keys = map.keys.toLongArray()
    Arrays.sort(keys)
    for (hash in keys) {
      val keyIds = map.get(hash) ?: continue
      file2KeyIds.append(hash, keyIds)
    }
  }

  fun findTargetsByFile(partialSnapshot: PersistentWorkspaceSnapshot, file: Path): Sequence<WorkspaceTargetKey> {
    val keyIds = read(empty = null) { file2KeyIds[FileHash(file).value] } ?: return emptySequence()
    return keyIds.asSequence().mapNotNull { partialSnapshot.keyId2Target.get(it) }
  }

  fun forEachFileMapping(partialSnapshot: PersistentWorkspaceSnapshot, action: (Long, List<WorkspaceTargetKey>) -> Unit) {
    read(empty = Unit) {
      val cursor = file2KeyIds.cursor(null)
      while (cursor.hasNext()) {
        val hash = cursor.next()
        action(hash, cursor.value.mapNotNull { partialSnapshot.keyId2Target.get(it) })
      }
    }
  }

  // a repeated flush of the same change must not make the store dirty
  fun putFileMapping(hash: Long, keyIds: IntArrayList) {
    if (!isValid() || file2KeyIds[hash] == keyIds) {
      return
    }
    // in contrast, we're using put() here
    file2KeyIds[hash] = keyIds
  }

  fun removeFileMapping(hash: Long) {
    if (!isValid() || !file2KeyIds.containsKey(hash)) {
      return
    }
    file2KeyIds.remove(hash)
  }

  fun fileCount(): Int = read(empty = 0) { file2KeyIds.size }

  @VisibleForTesting
  fun refCount(): Int = read(empty = 0) { refs.size }

  // <label id> -> <list of label id>
  fun saveExecutableTargets(map: Int2ObjectMap<IntArrayList>) {
    val keys = map.keys.toIntArray()
    Arrays.sort(keys)
    for (labelId in keys) {
      val keyIds = map.get(labelId) ?: continue
      executables.append(labelId, keyIds)
    }
  }

  fun findExecutableTargets(partialSnapshot: PersistentWorkspaceSnapshot, label: Label): List<Label> {
    val labelId = partialSnapshot.labelId2Label.getReverseOrDefault(label, -1)
    if (labelId < 0) {
      return listOf()
    }
    val executables = read(empty = null) { executables[labelId] } ?: return listOf()
    val executableLabels = ArrayList<Label>(executables.size)
    for (n in executables.indices) {
      val executableLabel = partialSnapshot.labelId2Label[executables.getInt(n)] ?: continue
      executableLabels.add(executableLabel)
    }
    return executableLabels
  }
}

private class EncodedWorkspaceTarget(
  val keyId: Int,
  val partialFrame: ValueFrame,
  val contentFrame: ValueFrame,

  // (dataId, frame) sorted ascending by dataId
  // TODO: maybe Int2ArrayMap<...> here?
  val dataFrames: List<Pair<Int, ValueFrame>>,
)

internal object BuildTargetPack {
  fun pack(keyId: Int, buildTargetId: Int): Long = (keyId.toLong() shl 32) or (buildTargetId.toLong() and 0xFFFF_FFFFL)
}
