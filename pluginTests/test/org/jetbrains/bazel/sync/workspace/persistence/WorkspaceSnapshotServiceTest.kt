package org.jetbrains.bazel.sync.workspace.persistence

import com.intellij.configurationStore.SettingsSavingComponent
import com.intellij.ide.impl.OpenProjectTask
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ex.ProjectManagerEx
import com.intellij.openapi.project.getProjectDataPath
import com.intellij.testFramework.junit5.TestApplication
import com.intellij.testFramework.junit5.fixture.tempPathFixture
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.h2.mvstore.MVMap
import org.h2.mvstore.MVStore
import org.h2.mvstore.type.IntegerDataType
import org.h2.mvstore.type.StringDataType
import org.jetbrains.bazel.commons.BzlmodRepoMapping
import org.jetbrains.bazel.commons.LanguageClass
import org.jetbrains.bazel.commons.RepoMappingDisabled
import org.jetbrains.bazel.commons.RuleType
import org.jetbrains.bazel.commons.TargetKind
import org.jetbrains.bazel.label.DependencyLabel
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.sync.JavaLanguageClass
import org.jetbrains.bazel.sync.workspace.languages.jvm.JavaToolchainData
import org.jetbrains.bazel.sync.workspace.languages.jvm.JvmBuildTarget
import org.jetbrains.bazel.sync.workspace.persistence.mvstore.PersistentWorkspaceSnapshotService
import org.jetbrains.bazel.sync.workspace.snapshot.CommonWorkspaceSyncConfig
import org.jetbrains.bazel.sync.workspace.snapshot.ExecutableTargetsIndex
import org.jetbrains.bazel.sync.workspace.snapshot.File2TargetMapBuilder
import org.jetbrains.bazel.sync.workspace.snapshot.FileToTargetMap
import org.jetbrains.bazel.sync.workspace.snapshot.OutputLocationCollectionBuilder
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceConfiguration
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceConfigurationId
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceConfigurationSummary
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceSnapshot
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceSnapshotMetadata
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetGraphBuilder
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import org.jetbrains.bazel.test.framework.target.TestBuildTarget
import org.jetbrains.bazel.test.framework.testBazelInfo
import org.jetbrains.bazel.test.framework.testproject.testFileToTargetMap
import org.jetbrains.bsp.protocol.BuildTarget
import org.jetbrains.bsp.protocol.OutputLocation
import org.jetbrains.bsp.protocol.OutputLocationCollection
import org.jetbrains.bsp.protocol.StringsCollection
import org.jetbrains.bsp.protocol.copy
import org.junit.jupiter.api.Test
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createDirectories
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.time.Duration.Companion.seconds

private val WORKSPACE_ROOT: Path = Path.of("/workspace")

@TestApplication
class WorkspaceSnapshotServiceTest {

  private val tempDir by tempPathFixture()

  private suspend fun <T> withProject(
    isNew: Boolean = false,
    saveOnClose: Boolean = true,
    action: suspend (Project) -> T,
  ): T {
    val projectDir = tempDir.resolve("project").createDirectories()
    val options = OpenProjectTask {
      isNewProject = isNew
      runConfigurators = false
      useDefaultProjectAsTemplate = false
    }
    val project = ProjectManagerEx.getInstanceEx().openProjectAsync(projectDir, options)
                  ?: error("failed to open project")
    (project.service<WorkspaceSnapshotService>() as? WorkspaceSnapshotServiceImpl)?.forcePersistent = true
    try {
      val result = action(project)
      // update() does not write, and the close below does not save
      if (saveOnClose) {
        project.getService(WorkspaceSnapshotService::class.java).save()
      }
      return result
    }
    finally {
      ProjectManagerEx.getInstanceEx().forceCloseProjectAsync(project, save = false)
    }
  }

  private suspend fun awaitLoadedSnapshot(project: Project): WorkspaceSnapshot {
    val service = project.getService(WorkspaceSnapshotService::class.java)
    return withTimeout(60.seconds) { service.snapshot.first { it !== WorkspaceSnapshot.EMPTY } }
  }

  private suspend fun WorkspaceSnapshotService.save() = (this as SettingsSavingComponent).save()

  private fun key(label: String): WorkspaceTargetKey = WorkspaceTargetKey(label = Label.parse(label))

  // the file map indexes only workspace sources, see `File2TargetMapBuilder`
  private fun sources(vararg relativePaths: String): OutputLocationCollection =
    OutputLocationCollectionBuilder.ofLocations(relativePaths.map { OutputLocation.Workspace(it) })

  private fun rawTarget(key: WorkspaceTargetKey, index: Int): BuildTarget =
    TestBuildTarget(
      key = key,
      dependencies = listOf(DependencyLabel(targetKey = key("@//deps:dep$index"))),
      kind = TargetKind(
        kind = "java_library",
        languageClasses = setOf(LanguageClass("java", setOf("java"))),
        ruleType = RuleType.LIBRARY,
      ),
      sources = sources("pkg$index/Main.java", "shared/Shared.java"),
      resources = OutputLocationCollection.EMPTY,
      data = listOf(
        JvmBuildTarget(javacOpts = StringsCollection.of(listOf("-parameters")), mainClass = "com.example.Main$index"),
        JavaToolchainData(sourceVersion = "17", targetVersion = "17"),
      ),
      generatorName = null,
      isTestOnly = false,
    )

  private fun buildSnapshot(): WorkspaceSnapshot {
    val targets = (0 until 3).map { n ->
      val targetKey = key("@//pkg$n:target")
      rawTarget(targetKey, n)
    }
    val configurationId = WorkspaceConfigurationId.of("cafe4242")
    return WorkspaceSnapshot(
      targets = InMemoryWorkspaceTargetMap(targets.associateBy { it.key }),
      workspaceName = "_main",
      configurations = mapOf(
        configurationId to WorkspaceConfiguration(
          id = configurationId,
          summary = WorkspaceConfigurationSummary(
            hash = "123456789",
            mnemonic = "darwin_arm64-fastbuild",
            platformName = "darwin",
            cpu = "arm64",
            isTool = false,
          ),
          fragments = listOf(),
        ),
      ),
      targetGraph = WorkspaceTargetGraphBuilder.build(
        rootTargets = setOf(targets.first().key),
        targets = targets,
      ),
      fileToTarget = FileToTargetMap.EMPTY,
      executableTargets = ExecutableTargetsIndex.EMPTY,
      syncConfigs = listOf(
        CommonWorkspaceSyncConfig(
          projectRootDir = Path.of("/workspace"),
          projectName = "e2e",
          importDepth = -1,
          dotIdeaPath = null,
        ),
      ),
      repoMapping = BzlmodRepoMapping(
        canonicalRepoNameToLocalPath = mapOf("rules_jvm~" to Path.of("/cache/rules_jvm")),
        apparentRepoNameToCanonicalName = mapOf("rules_jvm" to "rules_jvm~"),
        canonicalRepoNameToPath = mapOf("rules_jvm~" to Path.of("/external/rules_jvm")),
        nonLocalCanonicalRepoNames = setOf(),
      ),
      bazelInfo = testBazelInfo(workspaceRoot = WORKSPACE_ROOT),
      metadata = WorkspaceSnapshotMetadata(
        version = 1,
      ),
    ).let { it.copy(fileToTarget = File2TargetMapBuilder(it.bazelInfo, it.repoMapping).build(targets)) }
  }

  private fun assertSnapshotEquals(actual: WorkspaceSnapshot, expected: WorkspaceSnapshot) {
    actual.workspaceName shouldBe expected.workspaceName
    actual.configurations shouldBe expected.configurations
    actual.syncConfigs shouldBe expected.syncConfigs
    actual.repoMapping shouldBe expected.repoMapping

    val expectedTargets = expected.targets.allTargets().toList()
    actual.targetGraph.allTargets.toSet() shouldBe expectedTargets.map { it.key }.toSet()
    for (expectedRaw in expectedTargets) {
      val actualRaw = actual.targets.findTargetByKey(expectedRaw.key)
      actualRaw.shouldNotBeNull()
      actualRaw.kind shouldBe expectedRaw.kind
      actualRaw.dependencies shouldBe expectedRaw.dependencies
      actualRaw.sources shouldBe expectedRaw.sources
      actualRaw.data.toSet() shouldBe expectedRaw.data.toSet()
    }

    actual.fileToTarget.getTargetsByFile(Path.of("/workspace/pkg1/Main.java")) shouldBe listOf(key("@//pkg1:target"))
    actual.fileToTarget.getTargetsByFile(Path.of("/workspace/shared/Shared.java")).toSet() shouldBe
      expectedTargets.map { it.key }.toSet()
  }

  @Test
  fun `snapshot survives project restarts and re-persist cycles`(): Unit = runBlocking {
    val expected = buildSnapshot()

    withProject(isNew = true) { project ->
      project.getService(WorkspaceSnapshotService::class.java).update { expected to Unit }
    }

    withProject { project ->
      val loaded = awaitLoadedSnapshot(project)
      assertSnapshotEquals(loaded, expected)
      project.getService(WorkspaceSnapshotService::class.java).update { it.copy(targets = expected.targets) to Unit }
    }

    withProject { project ->
      val restored = awaitLoadedSnapshot(project)
      assertSnapshotEquals(restored, expected)
    }
  }

  @Test
  fun `update publishes the snapshot in memory and the store publishes the snapshot of the file`(): Unit = runBlocking {
    val expected = buildSnapshot()
    val memoryReads = AtomicInteger()
    val countingTargets = object : WorkspaceTargetMap by expected.targets {
      override fun findTargetByKey(key: WorkspaceTargetKey): BuildTarget? {
        memoryReads.incrementAndGet()
        return expected.targets.findTargetByKey(key)
      }
    }
    val updated = expected.copy(targets = countingTargets)

    withProject(isNew = true) { project ->
      val service = project.getService(WorkspaceSnapshotService::class.java)
      val (published, _) = service.update { updated to Unit }

      (published === updated) shouldBe true

      service.save()
      val stored = service.currentSnapshot()
      (stored === published) shouldBe false
      assertSnapshotEquals(stored, expected)
      memoryReads.get() shouldBe 0

      // the first snapshot still reads from memory
      published.targets.findTargetByKey(key("@//pkg0:target")).shouldNotBeNull()
      memoryReads.get() shouldBe 1
    }
  }

  @Test
  fun `writer stores a published snapshot without a save`(): Unit = runBlocking {
    val expected = buildSnapshot()

    withProject(isNew = true) { project ->
      val service = project.getService(WorkspaceSnapshotService::class.java)
      val (published, _) = service.update { expected to Unit }

      val stored = withTimeout(60.seconds) { service.snapshot.first { it !== published } }
      assertSnapshotEquals(stored, expected)
      databaseFiles(project) shouldBe listOf("snapshot_db.data")
    }
  }

  @Test
  fun `updater that returns the same snapshot does not store`(): Unit = runBlocking {
    withProject(isNew = true) { project ->
      val service = project.getService(WorkspaceSnapshotService::class.java)
      val (published, _) = service.update { it to Unit }
      published shouldBe WorkspaceSnapshot.EMPTY
      databaseFiles(project) shouldBe emptyList()
    }
  }

  @Test
  fun `a failed store keeps the published snapshot and the previous file`(): Unit = runBlocking {
    val expected = buildSnapshot()

    withProject(isNew = true) { project ->
      project.getService(WorkspaceSnapshotService::class.java).update { expected to Unit }
    }

    withProject { project ->
      val service = project.getService(WorkspaceSnapshotService::class.java)
      val loaded = awaitLoadedSnapshot(project)
      val failingTargets = object : WorkspaceTargetMap by expected.targets {
        override fun allTargets(): Sequence<BuildTarget> = throw IOException("store failure")
      }

      val (published, _) = service.update { it.copy(targets = failingTargets, workspaceName = "failed") to Unit }
      shouldThrow<IOException> { service.save() }
      (service.currentSnapshot() === published) shouldBe true
      assertSnapshotEquals(loaded, expected)

      // the save at the end of withProject must not fail again
      service.update { loaded to Unit }
    }

    withProject { project ->
      assertSnapshotEquals(awaitLoadedSnapshot(project), expected)
    }
  }

  @Test
  fun `currentSnapshot awaits the initial load without any flow collector`(): Unit = runBlocking {
    val expected = buildSnapshot()

    withProject(isNew = true) { project ->
      val service = project.getService(WorkspaceSnapshotService::class.java)
      withTimeout(60.seconds) { service.currentSnapshot() } shouldBe WorkspaceSnapshot.EMPTY
      service.update { expected to Unit }
    }

    withProject { project ->
      val service = project.getService(WorkspaceSnapshotService::class.java)
      val current = withTimeout(60.seconds) { service.currentSnapshot() }
      assertSnapshotEquals(current, expected)
    }
  }

  @Test
  fun `an update that changes, removes, and adds targets survives restart`(): Unit = runBlocking {
    val expected = buildSnapshot()

    withProject(isNew = true) { project ->
      project.getService(WorkspaceSnapshotService::class.java).update { expected to Unit }
    }

    val changedKey = key("@//pkg1:target")
    val changed = rawTarget(changedKey, 1).let { it.copy(info = it.info.copy(isTestOnly = true)) }
    val removedKey = key("@//pkg2:target")
    val addedKey = key("@//pkg3:target")
    val added = rawTarget(addedKey, 3)
    val pkg0 = expected.targets.findTargetByKey(key("@//pkg0:target"))
    pkg0.shouldNotBeNull()

    withProject { project ->
      val service = project.getService(WorkspaceSnapshotService::class.java)
      awaitLoadedSnapshot(project)
      service.update { snapshot ->
        val targets = listOf(pkg0, changed, added)
        snapshot.copy(
          targets = InMemoryWorkspaceTargetMap(targets.associateBy { it.key }),
          fileToTarget = File2TargetMapBuilder(snapshot.bazelInfo, snapshot.repoMapping).build(targets),
        ) to Unit
      }
    }

    withProject { project ->
      val restored = awaitLoadedSnapshot(project)

      val changedTarget = restored.targets.findTargetByKey(changedKey)
      changedTarget.shouldNotBeNull()
      changedTarget.isTestOnly shouldBe true

      restored.targets.findTargetByKey(removedKey) shouldBe null

      val addedTarget = restored.targets.findTargetByKey(addedKey)
      addedTarget.shouldNotBeNull()

      val target = restored.targets.findTargetByKey(key("@//pkg0:target"))
      target.shouldNotBeNull()
      target.sources shouldBe sources("pkg0/Main.java", "shared/Shared.java")

      restored.fileToTarget.getTargetsByFile(Path.of("/workspace/pkg2/Main.java")) shouldBe emptyList()
      restored.fileToTarget.getTargetsByFile(Path.of("/workspace/pkg3/Main.java")) shouldBe listOf(addedKey)
      restored.fileToTarget.getTargetsByFile(Path.of("/workspace/shared/Shared.java")).toSet() shouldBe
        setOf(key("@//pkg0:target"), changedKey, addedKey)
    }
  }

  @Test
  fun `re-store drops file rows for removed sources`(): Unit = runBlocking {
    val changedKey = key("@//pkg1:target")
    val extraFile = "gen/pkg1/Gen.java"

    // pkg1 carries an extra source G in addition to its normal sources
    val base = buildSnapshot()
    base.targets.findTargetByKey(changedKey).shouldNotBeNull()
    // build the variant from the same recipe buildSnapshot() used, rather than reading one back to copy it
    val baseTarget = rawTarget(changedKey, 1)
    val withExtraSource = baseTarget.copy(
      sources = sources("pkg1/Main.java", "shared/Shared.java", extraFile),
    )
    val fileToTargetBuilder = File2TargetMapBuilder(base.bazelInfo, base.repoMapping)
    val storedTargets = base.targets.allTargets().associateBy { it.key } + (changedKey to withExtraSource)
    val expected = base.copy(
      targets = InMemoryWorkspaceTargetMap(storedTargets),
      fileToTarget = fileToTargetBuilder.build(storedTargets.values),
    )

    withProject(isNew = true) { project ->
      project.getService(WorkspaceSnapshotService::class.java).update { expected to Unit }
    }

    val changed = withExtraSource.copy(sources = baseTarget.sources)
    val reStoredTargets = storedTargets + (changedKey to changed)
    withProject { project ->
      val service = project.getService(WorkspaceSnapshotService::class.java)
      awaitLoadedSnapshot(project).fileToTarget
        .getTargetsByFile(WORKSPACE_ROOT.resolve(extraFile)) shouldBe listOf(changedKey)
      service.update { snapshot ->
        snapshot.copy(
          targets = InMemoryWorkspaceTargetMap(reStoredTargets),
          fileToTarget = fileToTargetBuilder.build(reStoredTargets.values),
        ) to Unit
      }
    }

    withProject { project ->
      val restored = awaitLoadedSnapshot(project)
      restored.fileToTarget.getTargetsByFile(WORKSPACE_ROOT.resolve(extraFile)) shouldBe emptyList()
      restored.fileToTarget.getTargetsByFile(Path.of("/workspace/pkg1/Main.java")) shouldBe listOf(changedKey)
      checkNotNull(restored.targets.findTargetByKey(changedKey))
    }
  }

  @Test
  fun `project close waits for the store in progress`(): Unit = runBlocking {
    val storeStarted = CountDownLatch(1)
    val storeRelease = CountDownLatch(1)
    val expected = buildSnapshot()
    // the store reads all targets under the store lock, block it there
    val blockingTargets = object : WorkspaceTargetMap by expected.targets {
      override fun allTargets(): Sequence<BuildTarget> {
        storeStarted.countDown()
        storeRelease.await(60, TimeUnit.SECONDS)
        return expected.targets.allTargets()
      }
    }

    val projectDir = tempDir.resolve("project").createDirectories()
    val project = ProjectManagerEx.getInstanceEx().openProjectAsync(
      projectDir,
      OpenProjectTask {
        isNewProject = true
        runConfigurators = false
        useDefaultProjectAsTemplate = false
      },
    ) ?: error("failed to open project")
    (project.service<WorkspaceSnapshotService>() as? WorkspaceSnapshotServiceImpl)?.forcePersistent = true
    var close: Deferred<Boolean>? = null
    try {
      // save() returns after store, so it runs beside the close
      launch(Dispatchers.Default) {
        val service = project.getService(WorkspaceSnapshotService::class.java)
        service.update { expected.copy(targets = blockingTargets) to Unit }
        service.save()
      }
      storeStarted.await(60, TimeUnit.SECONDS) shouldBe true

      val closing = async(Dispatchers.Default) { ProjectManagerEx.getInstanceEx().forceCloseProjectAsync(project, save = false) }
      close = closing
      withTimeout(60.seconds) {
        while (!closing.isCompleted && !isDisposeWaiting()) {
          delay(10)
        }
      }
      // dispose() must not complete and close the storage while the store runs
      closing.isCompleted shouldBe false
    }
    finally {
      storeRelease.countDown()
      // a failure before the close must not leak the project into the next tests
      if (close == null) {
        ProjectManagerEx.getInstanceEx().forceCloseProjectAsync(project, save = false)
      }
    }
    withTimeout(60.seconds) { checkNotNull(close).await() } shouldBe true
  }

  private fun isDisposeWaiting(): Boolean =
    Thread.getAllStackTraces().any { (thread, stack) ->
      (thread.state == Thread.State.WAITING || thread.state == Thread.State.TIMED_WAITING) &&
      stack.any { it.className == PersistentWorkspaceSnapshotService::class.java.name && it.methodName == "dispose" }
    }

  @Test
  fun `save before anything is stored does not create the database`(): Unit = runBlocking {
    withProject(isNew = true) { project ->
      val service = project.getService(WorkspaceSnapshotService::class.java)
      service.save()
      databaseFiles(project) shouldBe emptyList()
    }
  }

  @Test
  fun `database is one file after repeated stores`(): Unit = runBlocking {
    val expected = buildSnapshot()

    withProject(isNew = true) { project ->
      project.getService(WorkspaceSnapshotService::class.java).update { expected to Unit }
    }

    for (n in 1..2) {
      withProject { project ->
        awaitLoadedSnapshot(project)
        project.getService(WorkspaceSnapshotService::class.java).update { it.copy(workspaceName = "_main$n") to Unit }
      }
    }

    withProject { project ->
      val restored = awaitLoadedSnapshot(project)
      restored.workspaceName shouldBe "_main2"
      for (n in 0 until 3) {
        restored.targets.findTargetByKey(key("@//pkg$n:target")).shouldNotBeNull()
      }
      databaseFiles(project) shouldBe listOf("snapshot_db.data")
    }
  }

  private fun databaseFiles(project: Project): List<String> {
    val directory = project.getProjectDataPath("snapshot_db.data").parent
    return if (directory.isDirectory()) directory.listDirectoryEntries("snapshot_db*").map { it.name }.sorted() else emptyList()
  }

  @Test
  fun `an update that copies an older snapshot of the same file keeps all targets`(): Unit = runBlocking {
    val expected = buildSnapshot()

    withProject(isNew = true) { project ->
      project.getService(WorkspaceSnapshotService::class.java).update { expected to Unit }
    }

    withProject { project ->
      val service = project.getService(WorkspaceSnapshotService::class.java)
      val loaded = awaitLoadedSnapshot(project)

      service.update { snapshot -> snapshot.copy(workspaceName = "first") to Unit }
      service.update { loaded.copy(workspaceName = "second") to Unit }
    }

    withProject { project ->
      val restored = awaitLoadedSnapshot(project)
      restored.workspaceName shouldBe "second"
      for (n in 0 until 3) {
        restored.targets.findTargetByKey(key("@//pkg$n:target")).shouldNotBeNull()
      }
    }
  }

  @Test
  fun `an update that copies a snapshot of a replaced file is not stored`(): Unit = runBlocking {
    val expected = buildSnapshot()

    withProject(isNew = true) { project ->
      project.getService(WorkspaceSnapshotService::class.java).update { expected to Unit }
    }

    withProject { project ->
      val service = project.getService(WorkspaceSnapshotService::class.java)
      val loaded = awaitLoadedSnapshot(project)

      service.update { expected.copy(workspaceName = "new") to Unit }
      service.save()
      loaded.targets.findTargetByKey(key("@//pkg0:target")) shouldBe null

      service.update { loaded.copy(workspaceName = "stale") to Unit }
      service.currentSnapshot().workspaceName shouldBe "stale"
    }

    withProject { project ->
      val restored = awaitLoadedSnapshot(project)
      restored.workspaceName shouldBe "new"
      for (n in 0 until 3) {
        restored.targets.findTargetByKey(key("@//pkg$n:target")).shouldNotBeNull()
      }
    }
  }

  private fun executableTarget(
    key: WorkspaceTargetKey,
    deps: List<WorkspaceTargetKey> = emptyList(),
    executable: Boolean = false,
  ): BuildTarget =
    TestBuildTarget(
      key = key,
      dependencies = deps.map { DependencyLabel(targetKey = it) },
      kind = TargetKind(
        kind = if (executable) "java_binary" else "java_library",
        languageClasses = setOf(JavaLanguageClass.JAVA),
        ruleType = if (executable) RuleType.BINARY else RuleType.LIBRARY,
      ),
      sources = OutputLocationCollection.EMPTY,
      resources = OutputLocationCollection.EMPTY,
    )

  private fun binDependsOnLibSnapshot(): WorkspaceSnapshot {
    val libKey = key("@//lib:lib")
    val binKey = key("@//app:bin")
    val lib = executableTarget(libKey)
    val bin = executableTarget(binKey, deps = listOf(libKey), executable = true)
    return WorkspaceSnapshot(
      targets = InMemoryWorkspaceTargetMap(listOf(bin, lib).associateBy { it.key }),
      workspaceName = null,
      configurations = mapOf(),
      targetGraph = WorkspaceTargetGraphBuilder.build(rootTargets = setOf(binKey), targets = listOf(bin, lib)),
      fileToTarget = FileToTargetMap.EMPTY,
      executableTargets = ExecutableTargetsIndex.EMPTY,
      syncConfigs = listOf(
        CommonWorkspaceSyncConfig(
          projectRootDir = Path.of("/workspace"),
          projectName = "e2e",
          importDepth = -1,
          dotIdeaPath = null,
        ),
      ),
      repoMapping = RepoMappingDisabled,
      bazelInfo = testBazelInfo(workspaceRoot = WORKSPACE_ROOT),
      metadata = WorkspaceSnapshotMetadata(version = 1),
    )
  }

  @Test
  fun `executable targets index is recomputed on store and readable after reload`(): Unit = runBlocking {
    val libLabel = key("@//lib:lib").label
    val binLabel = key("@//app:bin").label
    val expected = binDependsOnLibSnapshot()

    withProject(isNew = true) { project ->
      project.getService(WorkspaceSnapshotService::class.java).update { expected to Unit }
    }

    withProject { project ->
      val restored = awaitLoadedSnapshot(project)
      restored.executableTargets.executableTargetsFor(libLabel).shouldContainExactly(binLabel)

      project.getService(WorkspaceSnapshotService::class.java).update { restored.copy() to Unit }
    }

    withProject { project ->
      val restored = awaitLoadedSnapshot(project)
      restored.executableTargets.executableTargetsFor(libLabel).shouldContainExactly(binLabel)
    }
  }

  @Test
  fun `executable index survives restart when one label is imported under several configurations`(): Unit = runBlocking {
    val libKey = key("@//lib:lib")
    val binKey = key("@//app:bin")
    val altConfiguration = WorkspaceConfigurationId.of("deadbeef")
    val libAltKey = WorkspaceTargetKey(label = libKey.label, configuration = altConfiguration)
    val binAltKey = WorkspaceTargetKey(label = binKey.label, configuration = altConfiguration)
    val targets = listOf(
      executableTarget(libKey),
      executableTarget(binKey, deps = listOf(libKey), executable = true),
      executableTarget(libAltKey),
      executableTarget(binAltKey, deps = listOf(libAltKey), executable = true),
    )
    val expected = WorkspaceSnapshot(
      targets = InMemoryWorkspaceTargetMap(targets.associateBy { it.key }),
      workspaceName = null,
      configurations = mapOf(),
      targetGraph = WorkspaceTargetGraphBuilder.build(rootTargets = setOf(binKey, binAltKey), targets = targets),
      fileToTarget = FileToTargetMap.EMPTY,
      executableTargets = ExecutableTargetsIndex.EMPTY,
      syncConfigs = listOf(
        CommonWorkspaceSyncConfig(
          projectRootDir = Path.of("/workspace"),
          projectName = "e2e",
          importDepth = -1,
          dotIdeaPath = null,
        ),
      ),
      repoMapping = RepoMappingDisabled,
      bazelInfo = testBazelInfo(workspaceRoot = WORKSPACE_ROOT),
      metadata = WorkspaceSnapshotMetadata(version = 1),
    )

    withProject(isNew = true) { project ->
      project.getService(WorkspaceSnapshotService::class.java).update { expected to Unit }
    }

    withProject { project ->
      val restored = awaitLoadedSnapshot(project)
      restored.executableTargets.executableTargetsFor(libKey.label).shouldContainExactly(binKey.label)
    }
  }

  @Test
  fun `file mapping point updates are instantly visible and survive save and reopen`(): Unit = runBlocking {
    val binKey = key("@//app:bin")
    val expected = binDependsOnLibSnapshot()
    val file = Path.of("/workspace/src/Extra.kt")

    withProject(isNew = true) { project ->
      val service = project.getService(WorkspaceSnapshotService::class.java)
      service.update { expected to Unit }
      service.save()

      val persisted = service.currentSnapshot()
      persisted.fileToTarget.getTargetsByFile(file) shouldBe emptyList()

      persisted.fileToTarget.addMapping(file, listOf(binKey))
      persisted.fileToTarget.getTargetsByFile(file).shouldContainExactly(binKey)

      service.save()
    }

    withProject { project ->
      val restored = awaitLoadedSnapshot(project)
      restored.fileToTarget.getTargetsByFile(file).shouldContainExactly(binKey)

      restored.fileToTarget.removeMapping(file)
      restored.fileToTarget.getTargetsByFile(file) shouldBe emptyList()
    }
  }

  @Test
  fun `one save stores the file mapping updates of a snapshot in memory`(): Unit = runBlocking {
    val binKey = key("@//app:bin")
    val expected = binDependsOnLibSnapshot().copy(fileToTarget = testFileToTargetMap())
    val file = Path.of("/workspace/src/Early.kt")

    withProject(isNew = true, saveOnClose = false) { project ->
      val service = project.getService(WorkspaceSnapshotService::class.java)
      val (published, _) = service.update { expected to Unit }
      published.fileToTarget.addMapping(file, listOf(binKey))
      published.fileToTarget.getTargetsByFile(file).shouldContainExactly(binKey)

      service.save()
      val stored = service.currentSnapshot()
      (stored === published) shouldBe false
      stored.fileToTarget.getTargetsByFile(file).shouldContainExactly(binKey)
    }

    withProject { project ->
      awaitLoadedSnapshot(project).fileToTarget.getTargetsByFile(file).shouldContainExactly(binKey)
    }
  }

  @Test
  fun `a file mapping update through the first snapshot after the store is not lost`(): Unit = runBlocking {
    val libKey = key("@//lib:lib")
    val expected = binDependsOnLibSnapshot().copy(fileToTarget = testFileToTargetMap())
    val file = Path.of("/workspace/src/Late.kt")

    withProject(isNew = true) { project ->
      val service = project.getService(WorkspaceSnapshotService::class.java)
      val (published, _) = service.update { expected to Unit }
      service.save()

      published.fileToTarget.addMapping(file, listOf(libKey))
      service.currentSnapshot().fileToTarget.getTargetsByFile(file).shouldContainExactly(libKey)
    }

    withProject { project ->
      awaitLoadedSnapshot(project).fileToTarget.getTargetsByFile(file).shouldContainExactly(libKey)
    }
  }

  @Test
  fun `a no-op update spanning a save preserves file membership on reopen`(): Unit = runBlocking {
    val base = binDependsOnLibSnapshot()
    val allowStore = CountDownLatch(1)
    val gatedTargets = object : WorkspaceTargetMap by base.targets {
      override fun allTargets(): Sequence<BuildTarget> {
        check(allowStore.await(30, TimeUnit.SECONDS))
        return base.targets.allTargets()
      }
    }
    val memory = base.copy(targets = gatedTargets, fileToTarget = testFileToTargetMap())
    val file = Path.of("/workspace/src/Added.kt")
    val owners = listOf(key("@//lib:lib"))

    withProject(isNew = true) { project ->
      val service = project.service<WorkspaceSnapshotService>()
      service.update { memory to Unit }
      try {
        service.update { previous ->
          (previous === memory) shouldBe true
          previous.fileToTarget.addMapping(file, owners)
          allowStore.countDown()
          service.save()
          service.currentSnapshot().fileToTarget.getTargetsByFile(file) shouldBe owners
          previous to Unit
        }
      }
      finally {
        allowStore.countDown()
      }
    }

    withProject { project ->
      awaitLoadedSnapshot(project).fileToTarget.getTargetsByFile(file) shouldBe owners
    }
  }

  @Test
  fun `copy of the snapshot in memory keeps its file mapping updates after store`(): Unit = runBlocking {
    val memory = binDependsOnLibSnapshot().copy(fileToTarget = testFileToTargetMap())
    val file = Path.of("/workspace/src/Copied.kt")
    val owners = listOf(key("@//lib:lib"))

    withProject(isNew = true) { project ->
      val service = project.service<WorkspaceSnapshotService>()
      val (published, _) = service.update { memory to Unit }
      published.fileToTarget.addMapping(file, owners)
      service.save()

      service.update { memory.copy(workspaceName = "copy") to Unit }
    }

    withProject { project ->
      val restored = awaitLoadedSnapshot(project)
      restored.workspaceName shouldBe "copy"
      restored.fileToTarget.getTargetsByFile(file) shouldBe owners
    }
  }

  @Test
  fun `reopen rejects published snapshot missing its string table`(): Unit = runBlocking {
    lateinit var db: Path
    withProject(isNew = true) { project ->
      db = project.getProjectDataPath("snapshot_db.data")
      project.service<WorkspaceSnapshotService>().update { buildSnapshot() to Unit }
    }

    MVStore.Builder().fileName(db.toString()).open().use { store ->
      store.hasMap("meta") shouldBe true
      store.hasMap("strings") shouldBe true
      val strings = MVMap.Builder<Int, String>()
        .keyType(IntegerDataType.INSTANCE)
        .valueType(StringDataType.INSTANCE)
        .singleWriter()
      store.removeMap(store.openMap("strings", strings))
      store.commit()
    }

    withProject(saveOnClose = false) { project ->
      val loaded = project.service<WorkspaceSnapshotService>().currentSnapshot()
      (loaded === WorkspaceSnapshot.EMPTY) shouldBe true
    }
  }
}
