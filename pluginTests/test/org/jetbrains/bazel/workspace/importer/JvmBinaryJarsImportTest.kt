package org.jetbrains.bazel.workspace.importer

import com.intellij.platform.util.progress.reportSequentialProgress
import com.intellij.platform.workspace.jps.entities.ModuleEntity
import com.intellij.platform.workspace.storage.MutableEntityStorage
import com.intellij.platform.workspace.storage.entities
import com.intellij.platform.workspace.storage.impl.url.toVirtualFileUrl
import com.intellij.testFramework.common.timeoutRunBlocking
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.jetbrains.bazel.commons.RepoMappingDisabled
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.progress.syncConsole
import org.jetbrains.bazel.sync.workspace.DefaultOutputLocationResolver
import org.jetbrains.bazel.sync.workspace.importer.BazelWorkspaceImporterFactory
import org.jetbrains.bazel.sync.workspace.importer.GlobalNamingContextBuilder
import org.jetbrains.bazel.sync.workspace.importer.ToolOutputRequestsCollector
import org.jetbrains.bazel.sync.workspace.importer.WorkspaceEnvironmentCapabilities
import org.jetbrains.bazel.sync.workspace.importer.WorkspaceImporterContext
import org.jetbrains.bazel.sync.workspace.importer.WorkspaceImporterPhase
import org.jetbrains.bazel.sync.workspace.importer.WorkspaceImporterResult
import org.jetbrains.bazel.sync.workspace.languages.jvm.JvmBuildTarget
import org.jetbrains.bazel.sync.workspace.snapshot.FileToTargetMap
import org.jetbrains.bazel.sync.workspace.snapshot.OutputLocationCollectionBuilder
import org.jetbrains.bazel.sync.workspace.snapshot.workspaceSnapshotOrNull
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.RecordingBazelOutFileHardLinks
import org.jetbrains.bazel.test.framework.testproject.bazelInfo
import org.jetbrains.bazel.test.framework.testproject.javaLibrary
import org.jetbrains.bazel.test.framework.testproject.outputBase
import org.jetbrains.bazel.test.framework.testproject.outputParser
import org.jetbrains.bazel.test.framework.testproject.sync
import org.jetbrains.bazel.test.framework.testproject.testBazelProjectFixture
import org.jetbrains.bazel.test.framework.testproject.virtualFileUrlManager
import org.jetbrains.bazel.test.framework.testproject.workspaceModel
import org.jetbrains.bazel.test.framework.testproject.workspaceRoot
import org.jetbrains.bazel.test.framework.testproject.writeFile
import org.jetbrains.bazel.workspace.ProjectViewGlobSet
import org.jetbrains.bazel.workspace.model.test.framework.TEST_OUTPUT_ROOT
import org.jetbrains.bazel.workspace.model.test.framework.createTestBuildTarget
import org.jetbrains.bazel.workspacemodel.entities.BazelProjectEntitySource
import org.jetbrains.bazel.workspacemodel.entities.jvmBinaryJarsEntity
import org.jetbrains.bsp.protocol.OutputLocation
import org.jetbrains.bsp.protocol.TaskGroupId
import org.junit.jupiter.api.Test
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

@BazelTestApplication
internal class JvmBinaryJarsImportTest {
  private val testBazel by testBazelProjectFixture()

  @Test
  fun `resolves jvmBinaryJarsEntity from execroot instead of hardlink cache`(): Unit = timeoutRunBlocking {
    val sourcePath = testBazel.workspaceRoot.resolve("app/Foo.java")
    sourcePath.parent.createDirectories()
    sourcePath.writeText("class Foo {}")
    val binaryOutput = OutputLocation.Output(TEST_OUTPUT_ROOT, "app/libfoo.jar")
    val target = createTestBuildTarget(
      id = Label.parse("//app:foo"),
      sources = listOf(sourcePath),
      data = listOf(
        JvmBuildTarget(binaryOutputs = OutputLocationCollectionBuilder.ofLocations(listOf(binaryOutput))),
      ),
    )

    val cacheRoot = testBazel.outputBase.resolve("hardlink-cache")
    val hardlinkResolver = DefaultOutputLocationResolver.createHardlinkResolving(
      testBazel.bazelInfo,
      RecordingBazelOutFileHardLinks(cacheRoot),
    )
    val execrootResolver = DefaultOutputLocationResolver.createExecrootResolving(testBazel.bazelInfo)
    val expectedExecrootJar = execrootResolver.resolve(binaryOutput).shouldNotBeNull()
    val hardlinkJar = hardlinkResolver.resolve(binaryOutput).shouldNotBeNull()
    hardlinkJar shouldNotBe expectedExecrootJar

    val storage = MutableEntityStorage.create()
    val resolved = mapOf(
      target.key to JvmResolvedTarget(
        key = target.key,
        libraries = emptyList(),
        jvmDependencies = emptyList(),
        javaHome = null,
        javaVersion = "",
      ),
    )
    val plan = JvmImportPlan(
      rawTargets = listOf(target),
      jvmResolved = resolved,
      resolveLocation = { hardlinkResolver.resolve(it) },
    )
    val naming = GlobalNamingContextBuilder.create(RepoMappingDisabled)
      .apply { plan.declareNames(this) }
      .build()
    val ctx = ImportContext(
      plan = plan,
      naming = naming,
      jvmResolved = resolved,
      repoMapping = RepoMappingDisabled,
      projectName = "test-project",
      projectBasePath = testBazel.workspaceRoot,
      defaultJdkName = null,
      testSourcesGlob = ProjectViewGlobSet.of(testBazel.workspaceRoot, emptyList()),
      fileToTargets = FileToTargetMap.EMPTY,
      virtualFileUrlManager = testBazel.virtualFileUrlManager,
      entitySource = BazelProjectEntitySource,
      excludeCompiledSourceCodeInsideJars = false,
      currentCompiledSourceExcludeEntity = null,
      resolveLocation = { hardlinkResolver.resolve(it) },
      resolveExecrootLocation = { execrootResolver.resolve(it) },
    )

    JvmTargetEntitiesBuilder(ctx).writeAll(storage)

    val module = storage.entities<ModuleEntity>().single()
    val binaryJars = module.jvmBinaryJarsEntity.shouldNotBeNull().jars
    binaryJars shouldContainExactly listOf(expectedExecrootJar.toVirtualFileUrl(testBazel.virtualFileUrlManager))
  }

  @Test
  fun `imports jvmBinaryJarsEntity from execroot instead of hardlink cache via JavaBazelWorkspaceImporter`() {
    testBazel.writeFile("app/Foo.java", "class Foo {}")
    val binaryOutput = OutputLocation.Output(TEST_OUTPUT_ROOT, "app/libfoo.jar")
    val target = javaLibrary("//app:foo") {
      srcs("app/Foo.java")
      data(JvmBuildTarget(binaryOutputs = OutputLocationCollectionBuilder.ofLocations(listOf(binaryOutput))))
    }
    testBazel.sync { targets(target) }
    val snapshot = testBazel.project.workspaceSnapshotOrNull.shouldNotBeNull()

    val cacheRoot = testBazel.outputBase.resolve("hardlink-cache")
    val hardLinks = RecordingBazelOutFileHardLinks(cacheRoot)
    val hardlinkResolver = DefaultOutputLocationResolver.createHardlinkResolving(snapshot.bazelInfo, hardLinks)
    val execrootResolver = DefaultOutputLocationResolver.createExecrootResolving(snapshot.bazelInfo)
    val expectedExecrootJar = execrootResolver.resolve(binaryOutput).shouldNotBeNull()
    val hardlinkJar = hardlinkResolver.resolve(binaryOutput).shouldNotBeNull()
    hardlinkJar shouldNotBe expectedExecrootJar

    val storage = MutableEntityStorage.create()
    val taskId = TaskGroupId.EMPTY.task("test-import")
    timeoutRunBlocking {
      reportSequentialProgress { reporter ->
        val context = WorkspaceImporterContext(
          project = testBazel.project,
          taskConsole = testBazel.project.syncConsole,
          progressReporter = reporter,
          vfuManager = testBazel.virtualFileUrlManager,
          currentSnapshot = testBazel.workspaceModel.currentSnapshot,
          outputResolver = hardlinkResolver,
          outputParser = snapshot.bazelInfo.outputParser(),
          outFileHardLinks = hardLinks,
          bazelInfo = snapshot.bazelInfo,
          capabilities = WorkspaceEnvironmentCapabilities(supportSdkTable = false),
        )
        val factory = BazelWorkspaceImporterFactory.EP_NAME.extensionList
          .single { it.javaClass.name == "org.jetbrains.bazel.workspace.importer.JavaBazelWorkspaceImporter\$Factory" }
        val importer = factory.createWorkspaceImporter(context)
        val namingBuilder = GlobalNamingContextBuilder.create(snapshot.repoMapping)
        importer.import(
          WorkspaceImporterPhase.Initialize(namingBuilder, ToolOutputRequestsCollector()),
          snapshot,
          taskId,
        ) shouldBe WorkspaceImporterResult.Success
        val naming = namingBuilder.build()
        importer.import(
          WorkspaceImporterPhase.WorkspaceApply(storage, BazelProjectEntitySource, naming),
          snapshot,
          taskId,
        ) shouldBe WorkspaceImporterResult.Success
      }
    }

    val module = storage.entities<ModuleEntity>().single()
    val binaryJars = module.jvmBinaryJarsEntity.shouldNotBeNull().jars
    binaryJars shouldContainExactly listOf(expectedExecrootJar.toVirtualFileUrl(testBazel.virtualFileUrlManager))
  }
}
