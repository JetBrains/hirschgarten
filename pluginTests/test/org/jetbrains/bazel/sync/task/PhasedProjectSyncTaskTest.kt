package org.jetbrains.bazel.sync.task

import com.intellij.build.BuildProgressListener
import com.intellij.build.events.BuildEvent
import com.intellij.build.events.FinishEvent
import com.intellij.build.events.MessageEvent
import com.intellij.build.events.ProgressBuildEvent
import com.intellij.build.events.StartBuildEvent
import com.intellij.internal.statistic.FUCollectorTestCase
import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.testFramework.LoggedErrorProcessor
import com.intellij.testFramework.registerOrReplaceServiceInstance
import com.intellij.testFramework.replaceService
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.bazelrunner.BazelInfoResolver
import org.jetbrains.bazel.commons.BazelInfo
import org.jetbrains.bazel.commons.BazelRelease
import org.jetbrains.bazel.commons.BazelStatus
import org.jetbrains.bazel.commons.RepoMapping
import org.jetbrains.bazel.config.BazelBackendBundle
import org.jetbrains.bazel.impl.flow.sync.TestProjectPreSyncHook
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.progress.ConsoleService
import org.jetbrains.bazel.progress.TaskConsole
import org.jetbrains.bazel.server.BazelServerConnection
import org.jetbrains.bazel.server.BazelServerFacade
import org.jetbrains.bazel.server.BazelServerService
import org.jetbrains.bazel.server.model.AspectSyncProject
import org.jetbrains.bazel.server.model.PhasedSyncProject
import org.jetbrains.bazel.sync.BazelOutFileHardLinks
import org.jetbrains.bazel.sync.ProjectPostSyncHook
import org.jetbrains.bazel.sync.ProjectPreSyncHook
import org.jetbrains.bazel.sync.ProjectSyncAbortException
import org.jetbrains.bazel.sync.ProjectSyncCompletionResult
import org.jetbrains.bazel.sync.ProjectSyncHook
import org.jetbrains.bazel.sync.ProjectSyncScope
import org.jetbrains.bazel.sync.status.SyncStatusService
import org.jetbrains.bazel.sync.workspace.mapper.phased.createMockTarget
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.testproject.aspectSyncServer
import org.jetbrains.bazel.test.framework.testproject.runProjectSync
import org.jetbrains.bazel.test.framework.testproject.targetIdeInfo
import org.jetbrains.bazel.test.framework.testproject.testBazelProjectFixture
import org.jetbrains.bazel.ui.console.task.TestTaskConsole
import org.jetbrains.bazel.workspace.model.test.framework.BuildServerMock
import org.jetbrains.bsp.protocol.TaskId
import org.jetbrains.bsp.protocol.WorkspaceBuildTargetParams
import org.jetbrains.bsp.protocol.WorkspaceBuildTargetPhasedParams
import org.jetbrains.bsp.protocol.WorkspaceDirectoriesResult
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.Path

@BazelTestApplication
@DisplayName("Phased ProjectSyncTask tests")
class PhasedProjectSyncTaskTest {
  private val testBazel by testBazelProjectFixture()

  @Test
  fun `should run a phased sync of a project without targets as one task with a subtree for each phase`() {
    // given
    val server = CountingServer(testBazel.project, testBazel.disposable)
    val console = installRecordingConsole(testBazel.project)
    val preSyncHook = TestProjectPreSyncHook()
    ProjectPreSyncHook.ep.point.registerExtension(preSyncHook, testBazel.disposable)
    val postSyncHook = RecordingPostSyncHook()
    ProjectPostSyncHook.ep.point.registerExtension(postSyncHook, testBazel.disposable)
    val syncHook = RecordingSyncHook()
    ProjectSyncHook.ep.point.registerExtension(syncHook, testBazel.disposable)

    // when
    val events = FUCollectorTestCase.collectLogEvents(testBazel.disposable) {
      testBazel.runProjectSync(ProjectSyncScope.Full(build = true, phased = true))
    }.filter { it.group.id == "bazel.sync" }.map { it.event }

    // then the sync has one task, and the task has a subtree for each phase
    console.taskTitles shouldBe listOf(phasedTaskTitle())
    console.subtaskTitlesOfTask() shouldContainExactly listOf(
      BazelBackendBundle.message("console.task.execute.pre.sync.hooks"),
      BazelBackendBundle.message("console.task.sync.phase.first"),
      BazelBackendBundle.message("console.task.sync.phase.second"),
      BazelBackendBundle.message("console.task.clean.up.hard.links"),
    )
    console.finishMessages shouldContain BazelBackendBundle.message("console.task.sync.phase.first")

    // and the phases share one server and one `bazel info` call
    server.bazelInfoCalls.get() shouldBe 1
    server.serverCalls.get() shouldBe 1
    server.phasedTargetsCalls.get() shouldBe 1
    server.aspectTargetsCalls.get() shouldBe 1

    // and the phases share one hard-link session, which ends after the full project model of the second phase
    server.hardLinkSessions shouldContainExactly listOf(true)
    // and only the second phase makes the hard links visible before its project model update
    server.hardLinkModelUpdates.get() shouldBe 1

    // and the pre-sync hooks run once, the sync hooks and the post-sync hooks run in each phase
    preSyncHook.wasCalled shouldBe true
    val phases = listOf(SyncPhase.FIRST, SyncPhase.SECOND)
    syncHook.phases shouldContainExactly phases
    postSyncHook.phases shouldContainExactly phases
    postSyncHook.projectModelUpdated shouldContainExactly listOf(true, true)

    // and FUS gets one activity for each phase
    val started = events.filter { it.id == "sync.started" }
    started.map { it.data["sync_phase"] } shouldContainExactly listOf("FIRST_PHASE", "SECOND_PHASE")
    started.map { it.data["build_project"] } shouldContainExactly listOf(false, true)
    events.filter { it.id == "sync.finished" } shouldHaveSize 2

    SyncStatusService.getInstance(testBazel.project).status.value.let {
      it.startedSyncCount shouldBe 1
      it.lastOutcome?.completionResult shouldBe ProjectSyncCompletionResult.SUCCESS
    }
  }

  @Test
  fun `should run a phased sync for a full sync of a project that has targets`() {
    // given a project that a sync gave a target
    testBazel.aspectSyncServer(targetIdeInfo("//app:java", "java_library"))
    testBazel.runProjectSync()
    val server = CountingServer(testBazel.project, testBazel.disposable)
    val console = installRecordingConsole(testBazel.project)

    // when
    testBazel.runProjectSync(ProjectSyncScope.Full(build = false, phased = true))

    // then
    console.taskTitles shouldBe listOf(phasedTaskTitle())
    server.phasedTargetsCalls.get() shouldBe 1
    server.aspectTargetsCalls.get() shouldBe 1
  }

  @Test
  fun `should run the aspect phase only for a full sync that is not phased`() {
    // given
    val server = CountingServer(testBazel.project, testBazel.disposable)
    val console = installRecordingConsole(testBazel.project)
    val postSyncHook = RecordingPostSyncHook()
    ProjectPostSyncHook.ep.point.registerExtension(postSyncHook, testBazel.disposable)

    // when
    val events = FUCollectorTestCase.collectLogEvents(testBazel.disposable) {
      testBazel.runProjectSync(ProjectSyncScope.Full(build = false, phased = false))
    }.filter { it.group.id == "bazel.sync" }.map { it.event }

    // then
    console.taskTitles shouldBe listOf(syncTaskTitle())
    console.subtaskTitlesOfTask().filter { it in phaseTitles() } shouldBe emptyList()
    server.phasedTargetsCalls.get() shouldBe 0
    server.aspectTargetsCalls.get() shouldBe 1
    postSyncHook.phases shouldContainExactly listOf(SyncPhase.SECOND)
    events.filter { it.id == "sync.started" }.map { it.data["sync_phase"] } shouldContainExactly listOf("SECOND_PHASE")
  }

  @Test
  fun `should stop the sync when Bazel fails fatally in the first phase`() {
    // given
    val server = CountingServer(
      testBazel.project, testBazel.disposable,
      phasedSyncProject = emptyPhasedSyncProject().copy(bazelStatus = BazelStatus.OOM_ERROR),
    )
    val console = installRecordingConsole(testBazel.project)
    val postSyncHook = RecordingPostSyncHook()
    ProjectPostSyncHook.ep.point.registerExtension(postSyncHook, testBazel.disposable)

    // when
    val events = FUCollectorTestCase.collectLogEvents(testBazel.disposable) {
      testBazel.runProjectSync(ProjectSyncScope.Full(build = false, phased = true))
    }.filter { it.group.id == "bazel.sync" }.map { it.event }

    // then the second phase does not run
    server.aspectTargetsCalls.get() shouldBe 0
    console.subtaskTitlesOfTask().filter { it in phaseTitles() } shouldContainExactly listOf(BazelBackendBundle.message("console.task.sync.phase.first"))
    console.errors shouldContain BazelBackendBundle.message("console.task.sync.phase.first.fatal", BazelStatus.OOM_ERROR)

    // and the hard links of the previous sync stay
    server.hardLinkSessions shouldContainExactly listOf(false)

    // and the post-sync hooks run for the first phase, and then for the second phase, so the sync ends with them
    postSyncHook.phases shouldContainExactly listOf(SyncPhase.FIRST, SyncPhase.SECOND)
    postSyncHook.projectModelUpdated shouldContainExactly listOf(false, false)

    events.filter { it.id == "sync.started" }.map { it.data["sync_phase"] } shouldContainExactly listOf("FIRST_PHASE")
    SyncStatusService.getInstance(testBazel.project).status.value.lastOutcome?.completionResult shouldBe ProjectSyncCompletionResult.FAILURE
  }

  @Test
  fun `should run the post-sync hooks of the second phase when a phased sync stops before its first phase`() {
    // given
    val server = CountingServer(testBazel.project, testBazel.disposable)
    installRecordingConsole(testBazel.project)
    ProjectPreSyncHook.ep.point.registerExtension(AbortingPreSyncHook(), testBazel.disposable)
    val postSyncHook = RecordingPostSyncHook()
    ProjectPostSyncHook.ep.point.registerExtension(postSyncHook, testBazel.disposable)

    // when
    testBazel.runProjectSync(ProjectSyncScope.Full(build = false, phased = true))

    // then
    server.phasedTargetsCalls.get() shouldBe 0
    postSyncHook.phases shouldContainExactly listOf(SyncPhase.SECOND)
    postSyncHook.projectModelUpdated shouldContainExactly listOf(false)
  }

  @ParameterizedTest(name = "the first phase fails with an exception: {0}")
  @ValueSource(booleans = [true, false])
  fun `should run the second phase after a failure of the first phase that is not fatal`(throws: Boolean) {
    // given a query that fails, or a query with errors and no targets
    val server = CountingServer(
      testBazel.project, testBazel.disposable,
      phasedSyncProject = emptyPhasedSyncProject().copy(bazelStatus = BazelStatus.BUILD_ERROR),
      phasedFailure = if (throws) IllegalStateException(FIRST_PHASE_FAILURE) else null,
    )
    val console = installRecordingConsole(testBazel.project)
    val postSyncHook = RecordingPostSyncHook()
    ProjectPostSyncHook.ep.point.registerExtension(postSyncHook, testBazel.disposable)

    // when
    LoggedErrorProcessor.executeWith<RuntimeException>(IgnoreFirstPhaseFailure) {
      testBazel.runProjectSync(ProjectSyncScope.Full(build = false, phased = true))
    }

    // then
    server.aspectTargetsCalls.get() shouldBe 1
    console.finishMessages shouldContain BazelBackendBundle.message("console.task.sync.phase.first")
    postSyncHook.phases shouldContainExactly listOf(SyncPhase.FIRST, SyncPhase.SECOND)
    postSyncHook.projectModelUpdated shouldContainExactly listOf(false, true)
    SyncStatusService.getInstance(testBazel.project).status.value.lastOutcome?.completionResult shouldBe ProjectSyncCompletionResult.SUCCESS
  }

  @Test
  fun `should give the aspect phase each target of the query, also a target of an unsupported kind`() {
    // given a query that finds an alias, which the first phase cannot map, a library and a manual library
    val server = CountingServer(
      testBazel.project, testBazel.disposable,
      phasedSyncProject = emptyPhasedSyncProject().copy(
        modules = listOf(
          createMockTarget(name = "//:macro", kind = "alias"),
          createMockTarget(name = "//:impl", kind = "java_library"),
          createMockTarget(name = "//:hidden", kind = "java_library", tags = listOf("manual")),
        ).associateBy { Label.parse(it.rule.name) },
      ),
    )

    // when
    testBazel.runProjectSync(ProjectSyncScope.Full(build = false, phased = true))

    // then the sharding of the aspect phase gets the alias, but not the manual library
    server.aspectAllTargets shouldContainExactly listOf(listOf(Label.parse("//:macro"), Label.parse("//:impl")))
  }

  @Test
  fun `should give the aspect phase no targets of a query with errors`() {
    // given a query with errors, which can leave out targets
    val server = CountingServer(
      testBazel.project, testBazel.disposable,
      phasedSyncProject = emptyPhasedSyncProject().copy(
        modules = listOf(createMockTarget(name = "//:impl", kind = "java_library")).associateBy { Label.parse(it.rule.name) },
        bazelStatus = BazelStatus.BUILD_ERROR,
      ),
    )

    // when
    testBazel.runProjectSync(ProjectSyncScope.Full(build = false, phased = true))

    // then the sharding of the aspect phase uses the targets of the project view
    server.aspectAllTargets shouldContainExactly listOf(null)
  }

  @Test
  fun `should compute the workspace directories one time for both phases`() {
    // given
    val server = CountingServer(testBazel.project, testBazel.disposable)
    val syncHook = RecordingSyncHook()
    ProjectSyncHook.ep.point.registerExtension(syncHook, testBazel.disposable)

    // when
    testBazel.runProjectSync(ProjectSyncScope.Full(build = false, phased = true))

    // then the directories sync hook runs in each phase, but the server computes the directories only in the first phase
    syncHook.phases shouldContainExactly listOf(SyncPhase.FIRST, SyncPhase.SECOND)
    server.workspaceDirectoriesCalls.get() shouldBe 1
  }

  @Test
  fun `should run the aspect phase only for a sync of targets`() {
    // given
    val server = CountingServer(testBazel.project, testBazel.disposable)
    val console = installRecordingConsole(testBazel.project)

    // when
    testBazel.runProjectSync(ProjectSyncScope.Targets(patterns = emptyList(), build = false))

    // then
    console.taskTitles shouldBe listOf(syncTaskTitle())
    server.phasedTargetsCalls.get() shouldBe 0
  }

  private fun phaseTitles(): List<String> = listOf(
    BazelBackendBundle.message("console.task.sync.phase.first"),
    BazelBackendBundle.message("console.task.sync.phase.second"),
  )

  private fun phasedTaskTitle(): String = "Bazel: " + BazelBackendBundle.message("console.task.phased.sync.title")

  private fun syncTaskTitle(): String = "Bazel: " + BazelBackendBundle.message("console.task.sync.title")

  private fun installRecordingConsole(project: Project): RecordingConsoleService {
    val console = RecordingConsoleService(project)
    project.replaceService(ConsoleService::class.java, console, testBazel.disposable)
    return console
  }
}

/**
 * A server with no targets in each phase. It counts the calls of each phase, of the server connection and of `bazel info`.
 */
private class CountingServer(
  project: Project,
  disposable: Disposable,
  phasedSyncProject: PhasedSyncProject = emptyPhasedSyncProject(),
  private val phasedFailure: Throwable? = null,
) {
  val bazelInfoCalls = AtomicInteger()
  val serverCalls = AtomicInteger()
  val phasedTargetsCalls = AtomicInteger()
  val aspectTargetsCalls = AtomicInteger()
  val workspaceDirectoriesCalls = AtomicInteger()

  /** The `allTargets` argument of each aspect phase. */
  val aspectAllTargets: MutableList<List<Label>?> = mutableListOf()

  /** The `fullProjectModelUpdated` argument of each end of a hard-link session. */
  val hardLinkSessions: MutableList<Boolean> = mutableListOf()

  /** The number of the calls of `onBeforeProjectModelUpdate`. */
  val hardLinkModelUpdates = AtomicInteger()

  private val hardLinks = object : BazelOutFileHardLinks by BazelOutFileHardLinks.NONE {
    override suspend fun onBeforeProjectModelUpdate() {
      hardLinkModelUpdates.incrementAndGet()
    }

    override suspend fun onAfterSync(fullProjectModelUpdated: Boolean) {
      hardLinkSessions += fullProjectModelUpdated
    }
  }

  private val server: BazelServerFacade = object : BuildServerMock(
    aspectSyncProject = AspectSyncProject(
      workspaceRoot = Path(""),
      bazelRelease = BazelRelease(9, 0),
      targetProtoPaths = emptySet(),
      rootTargets = emptySet(),
      configurations = emptyMap(),
      moduleDefinions = emptyMap(),
    ),
    phasedSyncProjectResult = phasedSyncProject,
  ) {
    override val outFileHardLinks: BazelOutFileHardLinks
      get() = hardLinks

    override suspend fun workspaceBuildTargets(params: WorkspaceBuildTargetParams): AspectSyncProject {
      aspectTargetsCalls.incrementAndGet()
      aspectAllTargets += params.allTargets
      return super.workspaceBuildTargets(params)
    }

    override suspend fun workspaceDirectories(repoMapping: RepoMapping, taskId: TaskId): WorkspaceDirectoriesResult {
      workspaceDirectoriesCalls.incrementAndGet()
      return super.workspaceDirectories(repoMapping, taskId)
    }

    override suspend fun workspaceBuildPhasedTargets(params: WorkspaceBuildTargetPhasedParams): PhasedSyncProject {
      phasedTargetsCalls.incrementAndGet()
      phasedFailure?.let { throw it }
      return super.workspaceBuildPhasedTargets(params)
    }
  }

  init {
    project.registerOrReplaceServiceInstance(
      BazelServerService::class.java,
      object : BazelServerService {
        override val connection: BazelServerConnection = object : BazelServerConnection {
          override suspend fun <T> runWithServer(taskId: TaskId?, bazelInfo: BazelInfo?, task: suspend (server: BazelServerFacade) -> T): T {
            serverCalls.incrementAndGet()
            return task(server)
          }
        }
      },
      disposable,
    )
    project.registerOrReplaceServiceInstance(
      BazelInfoResolver::class.java,
      object : BazelInfoResolver(project) {
        override suspend fun resolveBazelInfo(taskId: TaskId?, queryBazelBin: Boolean): BazelInfo {
          bazelInfoCalls.incrementAndGet()
          return server.bazelInfo
        }
      },
      disposable,
    )
  }
}

private fun emptyPhasedSyncProject(): PhasedSyncProject =
  PhasedSyncProject(workspaceRoot = Path(""), bazelRelease = BazelRelease(9, 0), modules = emptyMap())

private const val FIRST_PHASE_FAILURE = "the first phase fails"

/** Lets the test console log the failure of the first phase. Each other error fails the test. */
private object IgnoreFirstPhaseFailure : LoggedErrorProcessor() {
  override fun processError(category: String, message: String, details: Array<String>, t: Throwable?): Set<Action> =
    if (t?.message == FIRST_PHASE_FAILURE) Action.NONE else Action.ALL
}

private class RecordingPostSyncHook : ProjectPostSyncHook {
  val phases: MutableList<SyncPhase> = mutableListOf()
  val projectModelUpdated: MutableList<Boolean> = mutableListOf()

  override suspend fun onPostSync(environment: ProjectPostSyncHook.ProjectPostSyncHookEnvironment) {
    phases += environment.phase
    projectModelUpdated += environment.projectModelUpdated
  }
}

private class AbortingPreSyncHook : ProjectPreSyncHook {
  override suspend fun onPreSync(environment: ProjectPreSyncHook.ProjectPreSyncHookEnvironment) {
    throw ProjectSyncAbortException()
  }
}

private class RecordingSyncHook : ProjectSyncHook {
  val phases: MutableList<SyncPhase> = mutableListOf()

  override suspend fun onSync(environment: ProjectSyncHook.ProjectSyncHookEnvironment) {
    phases += environment.phase
  }
}

/** Records the tasks, the direct subtasks of each task and the finish messages of the sync console. */
private class RecordingConsoleService(project: Project) : ConsoleService {
  val taskTitles: MutableList<String> = mutableListOf()
  val finishMessages: MutableList<String> = mutableListOf()
  val errors: MutableList<String> = mutableListOf()
  private val taskIds = mutableSetOf<Any>()
  private val subtaskTitles = mutableListOf<String>()

  private val listener = BuildProgressListener { _: Any, event: BuildEvent ->
    synchronized(this) {
      when (event) {
        is StartBuildEvent -> {
          taskTitles += event.buildDescriptor.title
          taskIds += event.buildDescriptor.id
        }
        is ProgressBuildEvent -> if (event.parentId in taskIds) subtaskTitles += event.message
        is FinishEvent -> finishMessages += event.message
        is MessageEvent -> if (event.kind == MessageEvent.Kind.ERROR) errors += event.message.trimEnd()
      }
    }
  }

  override val syncConsole: TaskConsole = TestTaskConsole(project, listener, "")
  override val buildConsole: TaskConsole = TestTaskConsole(project, listener, "")

  fun subtaskTitlesOfTask(): List<String> = synchronized(this) { subtaskTitles.toList() }
}
