package org.jetbrains.bazel.sync.workspace.persistence.mvstore

import com.intellij.testFramework.common.timeoutRunBlocking
import com.intellij.testFramework.junit5.TestApplication
import com.intellij.testFramework.junit5.fixture.projectFixture
import com.intellij.testFramework.junit5.fixture.tempPathFixture
import io.kotest.matchers.longs.shouldBeLessThanOrEqual
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import it.unimi.dsi.fastutil.ints.IntArrayList
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import kotlinx.coroutines.runBlocking
import org.jetbrains.bazel.commons.LanguageClass
import org.jetbrains.bazel.commons.RepoMappingDisabled
import org.jetbrains.bazel.commons.RuleType
import org.jetbrains.bazel.commons.TargetKind
import org.jetbrains.bazel.label.DependencyLabel
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.sync.workspace.DefaultOutputLocationResolver
import org.jetbrains.bazel.sync.workspace.languages.jvm.JavaToolchainData
import org.jetbrains.bazel.sync.workspace.languages.jvm.JvmBuildTarget
import org.jetbrains.bazel.sync.workspace.persistence.WorkspaceTypeContributor
import org.jetbrains.bazel.sync.workspace.snapshot.FileHash
import org.jetbrains.bazel.sync.workspace.snapshot.MissingGeneratedSources
import org.jetbrains.bazel.sync.workspace.snapshot.OutputLocationCollectionBuilder
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceSnapshotMetadata
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetGraph
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import org.jetbrains.bazel.sync.workspace.snapshot.findBuildData
import org.jetbrains.bazel.test.framework.target.TestBuildTarget
import org.jetbrains.bazel.test.framework.testBazelInfo
import org.jetbrains.bazel.workspace.model.test.framework.TEST_OUTPUT_ROOT
import org.jetbrains.bsp.protocol.BuildTarget
import org.jetbrains.bsp.protocol.OutputLocation
import org.jetbrains.bsp.protocol.OutputLocationCollection
import org.jetbrains.bsp.protocol.StringsCollection
import org.jetbrains.bsp.protocol.copy
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.fileSize
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.writeBytes

@TestApplication
class SnapshotStorageTest {

  private val tempDir by tempPathFixture()
  private val project by projectFixture()

  private fun buildKryo(): SnapshotKryo {
    val entries = WorkspaceTypeContributor.EP_NAME.extensionList
      .flatMap { contributor -> contributor.contribute(project) }
    return SnapshotKryo(SnapshotTypeUniverse.build(entries))
  }

  private fun key(label: String): WorkspaceTargetKey = WorkspaceTargetKey(label = Label.parse(label))

  private val bazelInfo = testBazelInfo(workspaceRoot = Path.of("/workspace"))

  private val outputResolver = DefaultOutputLocationResolver.createHardlinkResolving(bazelInfo)

  private fun sources(
    vararg relativePaths: String,
    build: (List<OutputLocation>) -> OutputLocationCollection = OutputLocationCollectionBuilder::ofLocations,
  ): OutputLocationCollection = build(relativePaths.map { OutputLocation.Workspace(it) })

  private fun rawTarget(
    key: WorkspaceTargetKey,
    index: Int,
    buildSources: (List<OutputLocation>) -> OutputLocationCollection = OutputLocationCollectionBuilder::ofLocations,
  ): BuildTarget =
    TestBuildTarget(
      key = key,
      dependencies = listOf(DependencyLabel(targetKey = key("@//deps:dep$index"))),
      kind = TargetKind(
        kind = "java_library",
        languageClasses = setOf(LanguageClass("java", setOf("java"))),
        ruleType = RuleType.LIBRARY,
      ),
      sources = sources("pkg$index/Main.java", "shared/Shared.java", build = buildSources),
      resources = OutputLocationCollection.EMPTY,
      data = listOf(
        JvmBuildTarget(javacOpts = StringsCollection.of(listOf("-parameters")), mainClass = "com.example.Main$index"),
        JavaToolchainData(sourceVersion = "17", targetVersion = "17"),
      ),
      generatorName = null,
      isTestOnly = false,
    )

  private class SavedState(
    val targets: Map<WorkspaceTargetKey, BuildTarget>,
    val partial: PersistentWorkspaceSnapshot,
  )

  private fun saveAll(writer: SnapshotReader, count: Int): SavedState {
    val keyId2Target = Int2ObjectBiMap<WorkspaceTargetKey>()
    val labelId2Label = Int2ObjectBiMap<Label>()
    val targets = LinkedHashMap<WorkspaceTargetKey, BuildTarget>()
    val hash2KeyIds = Long2ObjectOpenHashMap<IntArrayList>()

    for (n in 0 until count) {
      val targetKey = key("@//pkg$n:target")
      val raw = rawTarget(targetKey, n)
      val keyId = n + 1
      keyId2Target[keyId] = targetKey
      labelId2Label[keyId] = targetKey.label
      targets[targetKey] = raw
      writer.saveTarget(WorkspaceTargetToSave(keyId = keyId, target = raw))
      raw.sources.getOutputLocations().mapNotNull(outputResolver::resolve).forEach { file ->
        hash2KeyIds.computeIfAbsent(FileHash(file).value) { IntArrayList() }.add(keyId)
      }
    }
    writer.saveFileToTargetMap(hash2KeyIds)

    val partial = PersistentWorkspaceSnapshot(
      workspaceName = null,
      configurations = emptyMap(),
      targetGraph = WorkspaceTargetGraph.EMPTY,
      syncConfigs = emptyList(),
      repoMapping = RepoMappingDisabled,
      bazelInfo = bazelInfo,
      metadata = WorkspaceSnapshotMetadata(version = 7),
      keyId2Target = keyId2Target,
      labelId2Label = labelId2Label,
    )
    return SavedState(targets, partial)
  }

  private fun assertComposedEquals(actual: BuildTarget?, expected: BuildTarget) {
    actual.shouldNotBeNull()
    actual.kind shouldBe expected.kind
    actual.dependencies shouldBe expected.dependencies
    actual.sources shouldBe expected.sources
    // composition orders data by registration id
    actual.data.toSet() shouldBe expected.data.toSet()
  }

  private suspend fun saveAllBulk(
    writer: SnapshotReader,
    count: Int,
    firstIndex: Int = 0,
    buildSources: (List<OutputLocation>) -> OutputLocationCollection = OutputLocationCollectionBuilder::ofLocations,
  ): SavedState {
    val keyId2Target = Int2ObjectBiMap<WorkspaceTargetKey>()
    val labelId2Label = Int2ObjectBiMap<Label>()
    val targets = LinkedHashMap<WorkspaceTargetKey, BuildTarget>()
    val hash2KeyIds = Long2ObjectOpenHashMap<IntArrayList>()
    val toSave = ArrayList<WorkspaceTargetToSave>(count)

    for (n in 0 until count) {
      val index = firstIndex + n
      val targetKey = key("@//pkg$index:target")
      val raw = rawTarget(targetKey, index, buildSources)
      val keyId = n + 1
      keyId2Target[keyId] = targetKey
      labelId2Label[keyId] = targetKey.label
      targets[targetKey] = raw
      toSave += WorkspaceTargetToSave(keyId = keyId, target = raw)
      raw.sources.getOutputLocations()
        .mapNotNull(outputResolver::resolve)
        .forEach { file -> hash2KeyIds.computeIfAbsent(FileHash(file).value) { IntArrayList() }.add(keyId) }
    }
    writer.saveTargets(toSave)
    writer.saveFileToTargetMap(hash2KeyIds)

    val partial = PersistentWorkspaceSnapshot(
      workspaceName = null,
      configurations = emptyMap(),
      targetGraph = WorkspaceTargetGraph.EMPTY,
      syncConfigs = emptyList(),
      repoMapping = RepoMappingDisabled,
      bazelInfo = bazelInfo,
      metadata = WorkspaceSnapshotMetadata(version = 7),
      keyId2Target = keyId2Target,
      labelId2Label = labelId2Label,
    )
    return SavedState(targets, partial)
  }

  @Test
  fun `missing generated sources survive reopening the snapshot`(): Unit = timeoutRunBlocking {
    val dbFile = tempDir.resolve("snapshot_db.data")
    val missingSources = OutputLocationCollectionBuilder.ofLocations(
      listOf(OutputLocation.Output(TEST_OUTPUT_ROOT, "Generated.java")),
    )
    val storage = SnapshotStorage(dbFile, buildKryo())
    val state: SavedState
    val expected: BuildTarget
    try {
      val writer = storage.createNext()
      state = saveAll(writer, count = 1)
      val target = state.targets.values.single()
      expected = target.copy(data = target.data + MissingGeneratedSources(missingSources))
      writer.saveTarget(WorkspaceTargetToSave(keyId = 1, target = expected))
      storage.publishNext()
    } finally {
      storage.close()
    }

    val reopenedStorage = SnapshotStorage(dbFile, buildKryo())
    try {
      val reopened = reopenedStorage.open().shouldNotBeNull()
      val restored = reopened.findOrLoadTarget(state.partial, expected.key).shouldNotBeNull()
      restored.findBuildData<MissingGeneratedSources>()?.sources shouldBe missingSources
      restored.sources shouldBe expected.sources
    } finally {
      reopenedStorage.close()
    }
  }

  @Test
  fun `bulk-saved targets through the string table after reopen`(): Unit = runBlocking {
    val dbFile = tempDir.resolve("snapshot_db.data")

    val state = SnapshotStorage(dbFile, buildKryo()).let { storage ->
      val state = saveAllBulk(storage.createNext(), count = 3)
      storage.publishNext()
      storage.close()
      state
    }

    val reopenedStorage = SnapshotStorage(dbFile, buildKryo())
    try {
      val reopened = reopenedStorage.open().shouldNotBeNull()
      for ((targetKey, raw) in state.targets) {
        assertComposedEquals(reopened.findOrLoadTarget(state.partial, targetKey), raw)
      }
      reopened.findTargetsByFile(state.partial, Path.of("/workspace/shared/Shared.java")).toSet() shouldBe state.targets.keys
    }
    finally {
      reopenedStorage.close()
    }
  }

  @Test
  fun `bulk-saved output locations are stored once in the ref table`(): Unit = runBlocking {
    val dbFile = tempDir.resolve("snapshot_db.data")
    val count = 5

    val state = SnapshotStorage(dbFile, buildKryo()).let { storage ->
      val state =
        saveAllBulk(storage.createNext(), count = count, buildSources = OutputLocationCollectionBuilder::ofLocations)
      storage.publishNext()
      storage.close()
      state
    }

    val distinctLocations = state.targets.values.flatMap { it.sources.getOutputLocations().toList() }.toSet()
    distinctLocations.size shouldBe count + 1

    val reopenedStorage = SnapshotStorage(dbFile, buildKryo())
    try {
      val reopened = reopenedStorage.open().shouldNotBeNull()
      // one more ref for the `javacOpts` that all targets share
      reopened.refCount() shouldBe distinctLocations.size + 1
      val loaded = state.targets.keys.map { reopened.findOrLoadTarget(state.partial, it).shouldNotBeNull() }
      for (target in loaded) {
        target.sources.getOutputLocations().toList() shouldBe state.targets.getValue(target.key).sources.getOutputLocations().toList()
      }
      val shared =
        loaded.map { target -> target.sources.getOutputLocations().first { it == OutputLocation.Workspace("shared/Shared.java") } }
      shared.all { it === shared.first() } shouldBe true
    }
    finally {
      reopenedStorage.close()
    }
  }

  @Test
  fun `bulk-saved strings collections are stored once in the ref table`(): Unit = runBlocking {
    val dbFile = tempDir.resolve("snapshot_db.data")

    val state = SnapshotStorage(dbFile, buildKryo()).let { storage ->
      val state = saveAllBulk(storage.createNext(), count = 5, buildSources = { OutputLocationCollection.EMPTY })
      storage.publishNext()
      storage.close()
      state
    }

    val reopenedStorage = SnapshotStorage(dbFile, buildKryo())
    try {
      val reopened = reopenedStorage.open().shouldNotBeNull()
      // sources are empty, so the shared `javacOpts` is the only ref
      reopened.refCount() shouldBe 1
      val javacOpts = state.targets.keys.map { targetKey ->
        val target = reopened.findOrLoadTarget(state.partial, targetKey).shouldNotBeNull()
        target.data.filterIsInstance<JvmBuildTarget>().single().javacOpts
      }
      javacOpts.first().asList() shouldBe listOf("-parameters")
      javacOpts.all { it === javacOpts.first() } shouldBe true
    }
    finally {
      reopenedStorage.close()
    }
  }

  @Test
  fun `targets survive commit and reopen`() {
    val dbFile = tempDir.resolve("snapshot_db.data")

    val state = SnapshotStorage(dbFile, buildKryo()).let { storage ->
      val state = saveAll(storage.createNext(), count = 3)
      storage.publishNext()
      storage.close()
      state
    }

    val reopenedStorage = SnapshotStorage(dbFile, buildKryo())
    val reopened = reopenedStorage.open().shouldNotBeNull()
    try {
      for ((targetKey, raw) in state.targets) {
        assertComposedEquals(reopened.findOrLoadTarget(state.partial, targetKey), raw)
      }
      reopened.findTargetsByFile(state.partial, Path.of("/workspace/shared/Shared.java")).toSet() shouldBe state.targets.keys
      reopened.findTargetsByFile(state.partial, Path.of("/workspace/pkg1/Main.java")).toList() shouldBe listOf(key("@//pkg1:target"))
    }
    finally {
      reopenedStorage.close()
    }
  }

  @Test
  fun `an info load returns the info of the saved target`() {
    val dbFile = tempDir.resolve("snapshot_db.data")

    val state = SnapshotStorage(dbFile, buildKryo()).let { storage ->
      val state = saveAll(storage.createNext(), count = 3)
      storage.publishNext()
      storage.close()
      state
    }

    val reopenedStorage = SnapshotStorage(dbFile, buildKryo())
    val reopened = reopenedStorage.open().shouldNotBeNull()
    try {
      for ((targetKey, raw) in state.targets) {
        reopened.findTargetInfo(state.partial, targetKey) shouldBe raw.info
      }
      reopened.findTargetInfo(state.partial, key("@//absent:target")) shouldBe null
    }
    finally {
      reopenedStorage.close()
    }
  }

  @Test
  fun `a typed data load returns only the data of that type`() {
    val dbFile = tempDir.resolve("snapshot_db.data")

    val state = SnapshotStorage(dbFile, buildKryo()).let { storage ->
      val state = saveAll(storage.createNext(), count = 2)
      storage.publishNext()
      storage.close()
      state
    }

    val reopenedStorage = SnapshotStorage(dbFile, buildKryo())
    val reopened = reopenedStorage.open().shouldNotBeNull()
    try {
      val targetKey = key("@//pkg1:target")
      reopened.findTargetData(state.partial, targetKey, JavaToolchainData::class.java) shouldBe
        JavaToolchainData(sourceVersion = "17", targetVersion = "17")
      reopened.findTargetData(state.partial, targetKey, JvmBuildTarget::class.java)?.mainClass shouldBe "com.example.Main1"
      reopened.findTargetData(state.partial, key("@//absent:target"), JvmBuildTarget::class.java) shouldBe null
    }
    finally {
      reopenedStorage.close()
    }
  }

  @Test
  fun `a closed reader gives no target`() {
    val dbFile = tempDir.resolve("snapshot_db.data")

    val state = SnapshotStorage(dbFile, buildKryo()).let { storage ->
      val state = saveAll(storage.createNext(), count = 1)
      storage.publishNext()
      storage.close()
      state
    }

    val targetKey = key("@//pkg0:target")
    val reopenedStorage = SnapshotStorage(dbFile, buildKryo())
    val reopened = reopenedStorage.open().shouldNotBeNull()
    reopenedStorage.close()

    reopened.findTargetInfo(state.partial, targetKey) shouldBe null
    reopened.findOrLoadTarget(state.partial, targetKey) shouldBe null
    reopened.findTargetData(state.partial, targetKey, JvmBuildTarget::class.java) shouldBe null
    reopened.scanAllTargetInfos(state.partial).toList() shouldBe emptyList()
    reopened.scanAllTargets(state.partial).toList() shouldBe emptyList()
  }

  @Test
  fun `a loaded target stays complete after its reader is closed`() {
    val dbFile = tempDir.resolve("snapshot_db.data")

    val state = SnapshotStorage(dbFile, buildKryo()).let { storage ->
      val state = saveAll(storage.createNext(), count = 1)
      storage.publishNext()
      storage.close()
      state
    }

    val targetKey = key("@//pkg0:target")
    val expected = state.targets.getValue(targetKey)
    val reopenedStorage = SnapshotStorage(dbFile, buildKryo())
    val target = reopenedStorage.open().shouldNotBeNull().findOrLoadTarget(state.partial, targetKey)
    reopenedStorage.close()

    target.shouldNotBeNull().info shouldBe expected.info
    assertComposedEquals(target, expected)
  }

  @Test
  fun `a full load is cached and also answers the info and the typed data`() {
    val dbFile = tempDir.resolve("snapshot_db.data")

    val state = SnapshotStorage(dbFile, buildKryo()).let { storage ->
      val state = saveAll(storage.createNext(), count = 1)
      storage.publishNext()
      storage.close()
      state
    }

    val reopenedStorage = SnapshotStorage(dbFile, buildKryo())
    val reopened = reopenedStorage.open().shouldNotBeNull()
    try {
      val targetKey = key("@//pkg0:target")
      val first = reopened.findOrLoadTarget(state.partial, targetKey).shouldNotBeNull()
      val second = reopened.findOrLoadTarget(state.partial, targetKey)

      (second === first) shouldBe true
      (reopened.findTargetInfo(state.partial, targetKey) === first.info) shouldBe true
      val cachedData = reopened.findTargetData(state.partial, targetKey, JavaToolchainData::class.java)
      first.data.any { it === cachedData } shouldBe true
    }
    finally {
      reopenedStorage.close()
    }
  }

  @Test
  fun `pages holding many values decode correctly`() {
    val dbFile = tempDir.resolve("snapshot_db.data")
    val count = 400

    val state = SnapshotStorage(dbFile, buildKryo()).let { storage ->
      val state = saveAll(storage.createNext(), count = count)
      storage.publishNext()
      storage.close()
      state
    }

    val reopenedStorage = SnapshotStorage(dbFile, buildKryo())
    val reopened = reopenedStorage.open().shouldNotBeNull()
    try {
      reopened.findTargetsByFile(state.partial, Path.of("/workspace/shared/Shared.java")).toSet() shouldBe state.targets.keys
      for (n in 0 until count) {
        reopened.findTargetsByFile(state.partial, Path.of("/workspace/pkg$n/Main.java")).toList() shouldBe listOf(key("@//pkg$n:target"))
      }
      for ((targetKey, raw) in state.targets) {
        assertComposedEquals(reopened.findOrLoadTarget(state.partial, targetKey), raw)
      }
    }
    finally {
      reopenedStorage.close()
    }
  }

  @Test
  fun `scanAllTargets streams every target in one pass`() {
    val dbFile = tempDir.resolve("snapshot_db.data")
    val state = SnapshotStorage(dbFile, buildKryo()).let { storage ->
      val state = saveAll(storage.createNext(), count = 50)
      storage.publishNext()
      storage.close()
      state
    }

    val storage = SnapshotStorage(dbFile, buildKryo())
    try {
      val reader = storage.open().shouldNotBeNull()
      val scanned = reader.scanAllTargets(state.partial).toList()
      scanned.map { it.key }.toSet() shouldBe state.targets.keys
      for (target in scanned) {
        assertComposedEquals(target, state.targets.getValue(target.key))
      }

      // the info scan gives the same infos and reads no other part
      reader.scanAllTargetInfos(state.partial).toList() shouldBe scanned.map { it.info }
    }
    finally {
      storage.close()
    }
  }

  @Test
  fun `a publish closes the previous reader`() {
    val dbFile = tempDir.resolve("snapshot_db.data")
    val storage = SnapshotStorage(dbFile, buildKryo())
    try {
      val previousState = saveAll(storage.createNext(), count = 2)
      val previous = storage.publishNext()
      val targetKey = key("@//pkg0:target")
      previous.findTargetInfo(previousState.partial, targetKey).shouldNotBeNull()

      val state = saveAll(storage.createNext(), count = 3)
      previous.findTargetInfo(previousState.partial, targetKey).shouldNotBeNull()
      val current = storage.publishNext()

      previous.findTargetInfo(previousState.partial, targetKey) shouldBe null
      previous.findOrLoadTarget(previousState.partial, targetKey) shouldBe null
      previous.scanAllTargets(previousState.partial).toList() shouldBe emptyList()
      previous.findTargetsByFile(previousState.partial, Path.of("/workspace/shared/Shared.java")).toList() shouldBe emptyList()
      previous.fileCount() shouldBe 0

      current.scanAllTargets(state.partial).map { it.key }.toSet() shouldBe state.targets.keys
    }
    finally {
      storage.close()
    }
  }

  @Test
  fun `a discarded store keeps the published snapshot`() {
    val dbFile = tempDir.resolve("snapshot_db.data")
    val storage = SnapshotStorage(dbFile, buildKryo())
    val state = try {
      val state = saveAll(storage.createNext(), count = 2)
      val published = storage.publishNext()

      saveAll(storage.createNext(), count = 5)
      snapshotFiles() shouldBe listOf("snapshot_db.data", "snapshot_db.data.tmp")
      storage.discardNext()

      snapshotFiles() shouldBe listOf("snapshot_db.data")
      published.scanAllTargets(state.partial).map { it.key }.toSet() shouldBe state.targets.keys
      state
    }
    finally {
      storage.close()
    }

    val reopenedStorage = SnapshotStorage(dbFile, buildKryo())
    try {
      val reopened = reopenedStorage.open().shouldNotBeNull()
      reopened.scanAllTargets(state.partial).map { it.key }.toSet() shouldBe state.targets.keys
    }
    finally {
      reopenedStorage.close()
    }
  }

  @Test
  fun `store retried after a discarded store reads back only the retried targets`(): Unit = runBlocking {
    val dbFile = tempDir.resolve("snapshot_db.data")
    val storage = SnapshotStorage(dbFile, buildKryo())
    try {
      saveAllBulk(storage.createNext(), count = 20)
      storage.discardNext()

      val state = saveAllBulk(storage.createNext(), count = 20, firstIndex = 100)
      val retried = storage.publishNext()

      val scanned = retried.scanAllTargets(state.partial).toList()
      scanned.map { it.key } shouldBe state.targets.keys.toList()
      for (target in scanned) {
        assertComposedEquals(target, state.targets.getValue(target.key))
      }
    }
    finally {
      storage.close()
    }
  }

  @Test
  fun `open gives no reader when no file exists and creates no file`() {
    val storage = SnapshotStorage(tempDir.resolve("snapshot_db.data"), buildKryo())
    try {
      storage.open() shouldBe null
      storage.tryCommit()
      snapshotFiles() shouldBe emptyList()
    }
    finally {
      storage.close()
    }
  }

  @Test
  fun `a file that is not a store gives no reader and the next publish replaces it`() {
    val dbFile = tempDir.resolve("snapshot_db.data")
    dbFile.writeBytes(ByteArray(8 * 1024) { 0x7f })

    val storage = SnapshotStorage(dbFile, buildKryo())
    try {
      storage.open() shouldBe null

      val state = saveAll(storage.createNext(), count = 2)
      val published = storage.publishNext()
      published.scanAllTargets(state.partial).map { it.key }.toSet() shouldBe state.targets.keys
      snapshotFiles() shouldBe listOf("snapshot_db.data")
    }
    finally {
      storage.close()
    }
  }

  @Test
  fun `close keeps the last committed state visible after reopen`(): Unit = runBlocking {
    val dbFile = tempDir.resolve("snapshot_db.data")
    val extraFile = Path.of("/workspace/extra/Extra.java")
    var previous: SavedState? = null

    for (round in 1..4) {
      val storage = SnapshotStorage(dbFile, buildKryo())
      try {
        val reopened = storage.open()
        if (previous != null) {
          reopened.shouldNotBeNull().findTargetsByFile(previous.partial, extraFile).toList() shouldBe listOf(key("@//pkg0:target"))
        }
        val state = saveAllBulk(storage.createNext(), count = 300)
        val current = storage.publishNext()
        current.putFileMapping(FileHash(extraFile).value, IntArrayList(intArrayOf(1)))
        storage.tryCommit()
        previous = state
      }
      finally {
        storage.close()
      }
    }
  }

  @Test
  fun `the file holds one snapshot after repeated stores`(): Unit = runBlocking {
    val dbFile = tempDir.resolve("snapshot_db.data")
    var firstSize = 0L

    for (round in 1..4) {
      val storage = SnapshotStorage(dbFile, buildKryo())
      try {
        storage.open()
        saveAllBulk(storage.createNext(), count = 300)
        storage.publishNext()
      }
      finally {
        storage.close()
      }

      snapshotFiles() shouldBe listOf("snapshot_db.data")
      val size = dbFile.fileSize()
      if (round == 1) {
        firstSize = size
      }
      else {
        // same targets, so each store gives a file of the size of the first one
        size shouldBeLessThanOrEqual firstSize + firstSize / 10
      }
    }
  }

  private fun snapshotFiles(): List<String> = tempDir.listDirectoryEntries("snapshot_db*").map { it.name }.sorted()
}
