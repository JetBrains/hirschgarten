package org.jetbrains.bazel.clion

import com.intellij.execution.RunManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.common.timeoutRunBlocking
import com.intellij.testFramework.replaceService
import com.jetbrains.cidr.lang.CLanguageKind
import com.jetbrains.cidr.lang.workspace.OCResolveConfigurations
import com.jetbrains.cidr.lang.workspace.OCWorkspace
import com.jetbrains.cidr.lang.workspace.OCWorkspaceListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.bazel.clion.workspace.CC_CLIENT_KEY
import org.jetbrains.bazel.clion.workspace.CcDebugSessionConfigurations
import org.jetbrains.bazel.clion.workspace.CcResolveConfiguration
import org.jetbrains.bazel.clion.workspace.encode
import org.jetbrains.bazel.clion.workspace.entities.CcResolveConfigurationTargetsEntity
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.run.config.BazelRunConfiguration
import org.jetbrains.bazel.run.config.BazelRunConfigurationType
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceAspectIds
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceConfigurationId
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.testproject.testBazelProjectFixture
import org.jetbrains.bazel.test.framework.testproject.updateWorkspaceModel
import org.jetbrains.bazel.test.framework.testproject.writeFile
import org.jetbrains.bazel.workspacemodel.entities.BazelProjectEntitySource
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

@BazelTestApplication
class CcDebugSessionChooserTest {
  private val testBazel by testBazelProjectFixture(openAfterCreation = false)
  private val project get() = testBazel.project

  @BeforeEach
  fun setUp(): Unit = timeoutRunBlocking {
    val workspace = OCWorkspace.getInstance(project)
    val model = workspace.getModifiableModel(CC_CLIENT_KEY, true)
    try {
      for (id in listOf("arm", "x86", "unrelated")) {
        model.addConfiguration(configurationId(id), id)
      }
      model.addConfiguration("plain", "Plain")
      model.preCommit()
      model.commitAndContribute()
    }
    finally {
      Disposer.dispose(model)
    }
  }

  @Test
  fun testNoDebugSession(): Unit = timeoutRunBlocking {
    assertThat(choose("arm", "x86")).isNull()
  }

  @Test
  fun testSelectsConfigurationOfDebugSession(): Unit = timeoutRunBlocking {
    debug("arm")
    assertThat(choose("x86", "arm")).isEqualTo("arm")

    debug("x86")
    assertThat(choose("arm", "x86")).isEqualTo("x86")
  }

  @Test
  fun testSwitchesTargetsWithTheSameConfiguration(): Unit = timeoutRunBlocking {
    val file = testBazel.writeFile("src/main.cpp")
    val apps = setFileConfigurations(file, listOf(app("default_app"), app("variant_app")))
    val session = CcDebugSessionConfigurations.getInstance(project)
    for ((target, expectedId) in apps + apps.first()) {
      session.update(listOf(target))
      assertThat(preselected(file)).isEqualTo(expectedId)
    }
  }

  @Test
  fun testUnknownTargetWithSharedConfiguration(): Unit = timeoutRunBlocking {
    val file = testBazel.writeFile("src/main.cpp")
    setFileConfigurations(file, listOf(app("default_app"), app("variant_app")))
    CcDebugSessionConfigurations.getInstance(project).update(listOf(app("other_app")))
    assertThat(preselected(file)).isNull()
  }

  @Test
  fun testImportedMappingSelectsSharedContext(): Unit = timeoutRunBlocking {
    val file = testBazel.writeFile("src/main.cpp")
    val apps = setFileConfigurations(file, listOf(app("default_app"), app("variant_app")))
    val otherTarget = app("other_app")
    val sharedContextId = apps.last().second
    storeImportedTargets(apps + (otherTarget to sharedContextId))

    CcDebugSessionConfigurations.getInstance(project).update(listOf(otherTarget))
    assertThat(preselected(file)).isEqualTo(sharedContextId)
  }

  @Test
  fun testImportedMappingRejectsUnrelatedTargetInSameConfiguration(): Unit = timeoutRunBlocking {
    debug("arm")
    assertThat(choose("x86", "arm")).isEqualTo("arm")

    val otherTarget = WorkspaceTargetKey(Label.parse("//app:other"), WorkspaceConfigurationId.of("arm"))
    storeImportedTargets(listOf(otherTarget to configurationId("arm")))
    assertThat(choose("x86", "arm")).isNull()
  }

  @Test
  fun testRunConfigurationPrefersDebuggedAspect(): Unit = timeoutRunBlocking {
    val file = testBazel.writeFile("src/main.cpp")
    val target = app("main")
    val withAspect = target.copy(aspectIds = WorkspaceAspectIds.of(listOf("variant")))
    val apps = setFileConfigurations(file, listOf(target, withAspect))
    storeImportedTargets(apps)
    selectRunConfiguration(target.label)

    for ((debugged, expectedId) in apps.reversed()) {
      CcDebugSessionConfigurations.getInstance(project).update(listOf(debugged))
      assertThat(preselected(file)).isEqualTo(expectedId)
    }
  }

  @Test
  fun testRunConfigurationSelectsItsTarget(): Unit = timeoutRunBlocking {
    val file = testBazel.writeFile("src/main.cpp")
    val apps = setFileConfigurations(file, listOf(app("default_app"), app("variant_app")))
    storeImportedTargets(apps)
    CcDebugSessionConfigurations.getInstance(project).update(listOf(apps.last().first))

    val (target, expectedId) = apps.first()
    selectRunConfiguration(target.label)
    assertThat(preselected(file)).isEqualTo(expectedId)
  }

  @Test
  fun testRootRelativeRunTargetSelectsItsContext(): Unit = timeoutRunBlocking {
    val file = testBazel.writeFile("main.cpp")
    val blue = app("blue").copy(label = Label.parse("//:blue"))
    val red = app("red").copy(label = Label.parse("//:red"))
    val apps = setFileConfigurations(file, listOf(blue, red))
    storeImportedTargets(apps)

    for ((label, expectedId) in listOf(":blue" to apps.first().second, ":red" to apps.last().second)) {
      selectRunConfiguration(Label.parse(label))
      assertThat(preselected(file)).isEqualTo(expectedId)
    }
  }

  @Test
  fun testUnlistedFileKeepsItsDirectoryContext(): Unit = timeoutRunBlocking {
    val neighbor = testBazel.writeFile("lib/lib.cc")
    val newFile = testBazel.writeFile("lib/new.cc")
    val mainFile = testBazel.writeFile("app/main.cc")
    val lib = app("lib").copy(label = Label.parse("//lib:lib"))
    val main = app("main").copy(label = Label.parse("//app:main"))
    val libId = CcResolveConfiguration.Identifier(1, lib.configuration).encode()
    val mainId = CcResolveConfiguration.Identifier(2, main.configuration).encode()
    val model = OCWorkspace.getInstance(project).getModifiableModel(CC_CLIENT_KEY, clear = true)
    try {
      model.addConfiguration(libId, "lib").addSource(neighbor, CLanguageKind.CPP)
      model.addConfiguration(mainId, "main").addSource(mainFile, CLanguageKind.CPP)
      model.preCommit()
      model.commitAndContribute()
    } finally {
      Disposer.dispose(model)
    }
    storeImportedTargets(listOf(lib to libId, main to mainId))

    selectRunConfiguration(main.label)
    val selectedId = readAction { OCResolveConfigurations.getPreselectedConfiguration(newFile, project)?.uniqueId }
    assertThat(selectedId).isEqualTo(libId)
  }

  @Test
  fun testDelayedSelectionEventKeepsNewerDebugTargets(): Unit = timeoutRunBlocking {
    Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
      coroutineScope {
        val releaseReset = CountDownLatch(1)
        try {
          val session = CcDebugSessionConfigurations(project, CoroutineScope(coroutineContext + dispatcher))
          project.replaceService(CcDebugSessionConfigurations::class.java, session, testBazel.disposable)
          dispatcher.executor.execute { releaseReset.await() }

          val target = app("main")
          setSelectedRunConfiguration(target.label)
          val pendingResets = coroutineContext.job.children.toList()
          assertThat(pendingResets).isNotEmpty()

          val debugged = target.copy(aspectIds = WorkspaceAspectIds.of(listOf("variant")))
          session.update(listOf(debugged))
          releaseReset.countDown()
          pendingResets.joinAll()
          assertThat(session.targets).containsExactly(debugged)
        } finally {
          releaseReset.countDown()
        }
      }
    }
  }

  @Test
  fun testRunConfigurationKeepsDebugSessionForDependency(): Unit = timeoutRunBlocking {
    val file = testBazel.writeFile("lib/shared.cpp")
    val appArm = WorkspaceTargetKey(Label.parse("//app:main"), WorkspaceConfigurationId.of("arm"))
    val appX86 = WorkspaceTargetKey(Label.parse("//app:main"), WorkspaceConfigurationId.of("x86"))
    val libArm = WorkspaceTargetKey(Label.parse("//lib:shared"), WorkspaceConfigurationId.of("arm"))
    val libX86 = WorkspaceTargetKey(Label.parse("//lib:shared"), WorkspaceConfigurationId.of("x86"))
    val libs = setFileConfigurations(file, listOf(libArm, libX86))
    val apps = listOf(appArm, appX86).map { it to CcResolveConfiguration.Identifier(2, it.configuration).encode() }
    storeImportedTargets(libs + apps)
    selectRunConfiguration(appArm.label)

    val session = CcDebugSessionConfigurations.getInstance(project)
    session.update(listOf(appArm, libArm))
    assertThat(preselected(file)).isEqualTo(libs.first().second)

    session.update(listOf(appX86, libX86))
    assertThat(preselected(file)).isEqualTo(libs.last().second)
  }

  @Test
  fun testPrefersConfigurationOfDebuggedTarget(): Unit = timeoutRunBlocking {
    debug("x86", "arm")
    assertThat(choose("arm", "x86")).isEqualTo("x86")
    assertThat(choose("unrelated", "arm")).isEqualTo("arm")
  }

  @Test
  fun testDoesNotSelectOutsideSlice(): Unit = timeoutRunBlocking {
    debug("arm")
    assertThat(choose("x86", "unrelated")).isNull()
  }

  @Test
  fun testUnknownConfiguration(): Unit = timeoutRunBlocking {
    debug("missing")
    assertThat(choose("arm", "x86")).isNull()
  }

  @Test
  fun testNotifiesResolutionEngine(): Unit = timeoutRunBlocking {
    val changed = CompletableDeferred<Unit>()
    project.messageBus.connect(project).subscribe(OCWorkspaceListener.TOPIC, object : OCWorkspaceListener {
      override fun selectedResolveConfigurationChanged() {
        changed.complete(Unit)
      }
    })

    debug("arm")
    changed.await()
    assertThat(choose("x86", "arm")).isEqualTo("arm")
  }

  @Test
  fun testIgnoresConfigurationsWithoutBazelIdentifier(): Unit = timeoutRunBlocking {
    debug("arm")
    assertThat(choose("plain")).isNull()
    assertThat(choose("plain", "arm")).isEqualTo("arm")
  }

  @Test
  fun testCanceledUpdateNotifiesOnRetry(): Unit = timeoutRunBlocking {
    debug("arm")
    val tracker = OCWorkspace.getInstance(project).modificationTrackers.selectedResolveConfigurationTracker
    val before = tracker.modificationCount

    coroutineScope {
      launch {
        currentCoroutineContext().cancel()
        debug("x86")
      }.join()
    }
    assertThat(tracker.modificationCount).isEqualTo(before)
    assertThat(choose("arm", "x86")).isEqualTo("arm")

    debug("x86")
    assertThat(tracker.modificationCount).isEqualTo(before + 1)
    assertThat(choose("arm", "x86")).isEqualTo("x86")
  }

  private fun app(name: String): WorkspaceTargetKey = WorkspaceTargetKey(Label.parse("//src:$name"), WorkspaceConfigurationId.of("e1e6329"))

  private suspend fun setFileConfigurations(file: VirtualFile, targets: List<WorkspaceTargetKey>): List<Pair<WorkspaceTargetKey, String>> {
    val configurationIds = targets.mapIndexed { i, target -> target to CcResolveConfiguration.Identifier(i, target.configuration).encode() }
    val model = OCWorkspace.getInstance(project).getModifiableModel(CC_CLIENT_KEY, clear = true)
    try {
      for ((target, id) in configurationIds) {
        model.addConfiguration(id, "${target.label} (${target.configuration.shortChecksum})").addSource(file, CLanguageKind.CPP)
      }
      model.preCommit()
      model.commitAndContribute()
    } finally {
      Disposer.dispose(model)
    }
    return configurationIds
  }

  private fun storeImportedTargets(configurations: List<Pair<WorkspaceTargetKey, String>>) {
    val targetsById = configurations.groupBy({ it.second }, { it.first })
    testBazel.updateWorkspaceModel { storage ->
      for ((id, targets) in targetsById) {
        storage.addEntity(CcResolveConfigurationTargetsEntity.create(id, targets, BazelProjectEntitySource))
      }
    }
  }

  /** Selects a new Bazel run configuration and waits until the listener forgets the debug session. */
  private suspend fun selectRunConfiguration(label: Label) {
    val session = CcDebugSessionConfigurations.getInstance(project)
    val forgotten = CompletableDeferred<Unit>()
    val connection = project.messageBus.connect()
    connection.subscribe(OCWorkspaceListener.TOPIC, object : OCWorkspaceListener {
      override fun selectedResolveConfigurationChanged() {
        if (session.targets.isEmpty()) forgotten.complete(Unit)
      }
    })
    try {
      setSelectedRunConfiguration(label)
      forgotten.await()
    } finally {
      connection.disconnect()
    }
  }

  private suspend fun setSelectedRunConfiguration(label: Label) {
    val runManager = RunManager.getInstanceAsync(project)
    withContext(Dispatchers.EDT) {
      val settings = runManager.createConfiguration("Run $label", BazelRunConfigurationType())
      (settings.configuration as BazelRunConfiguration).updateTargets(listOf(label))
      runManager.addConfiguration(settings)
      runManager.selectedConfiguration = settings
    }
  }

  private suspend fun preselected(file: VirtualFile): String? = readAction {
    val candidates = OCWorkspace.getInstance(project).getConfigurationsForFile(file)
    OCResolveConfigurations.findPreselectedConfiguration(project, candidates, null)?.uniqueId
  }

  private fun configurationId(id: String): String =
    CcResolveConfiguration.Identifier(0, WorkspaceConfigurationId.of(id)).encode()

  private suspend fun debug(vararg ids: String) {
    val target = Label.parse("//app:debug")
    CcDebugSessionConfigurations.getInstance(project).update(ids.map { WorkspaceTargetKey(target, WorkspaceConfigurationId.of(it)) })
  }

  private suspend fun choose(vararg ids: String): String? = readAction {
    val workspace = OCWorkspace.getInstance(project)
    val configurations = ids.map { requireNotNull(workspace.getConfigurationById(if (it == "plain") it else configurationId(it))) }
    val selected = OCResolveConfigurations.findPreselectedConfiguration(project, configurations, null)
    ids.getOrNull(configurations.indexOf(selected))
  }
}
