package org.jetbrains.bazel.python.sync

import com.google.devtools.intellij.aspect.Common.ArtifactLocation
import com.google.devtools.intellij.ideinfo.IntellijIdeInfo
import com.intellij.bazel.python.backend.BazelPyImportResolver
import com.intellij.bazel.python.backend.findBazelPythonShortestQualifiedName
import com.intellij.bazel.python.backend.sync.PythonLanguagePlugin
import com.intellij.openapi.application.readAction
import com.intellij.platform.util.progress.reportSequentialProgress
import com.intellij.platform.workspace.storage.MutableEntityStorage
import com.intellij.psi.PsiManager
import com.intellij.psi.util.QualifiedName
import com.intellij.testFramework.common.timeoutRunBlocking
import com.jetbrains.python.psi.PyFile
import com.jetbrains.python.psi.resolve.PyQualifiedNameResolveContextImpl
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.jetbrains.bazel.commons.BazelInfo
import org.jetbrains.bazel.commons.RepoMappingDisabled
import org.jetbrains.bazel.commons.RuleType
import org.jetbrains.bazel.commons.TargetKind
import org.jetbrains.bazel.languages.projectview.ProjectView
import org.jetbrains.bazel.progress.syncConsole
import org.jetbrains.bazel.python.lang.PythonLanguageClass
import org.jetbrains.bazel.sync.workspace.BazelResolvedWorkspace
import org.jetbrains.bazel.sync.workspace.importer.WorkspaceEnvironmentCapabilities
import org.jetbrains.bazel.sync.workspace.importer.WorkspaceImporterHelper
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceSnapshotBuilder
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.testproject.bazelInfo
import org.jetbrains.bazel.test.framework.testproject.buildServer
import org.jetbrains.bazel.test.framework.testproject.buildTarget
import org.jetbrains.bazel.test.framework.testproject.testBazelProjectFixture
import org.jetbrains.bazel.test.framework.testproject.workspaceRoot
import org.jetbrains.bazel.test.framework.testproject.writeFile
import org.jetbrains.bazel.workspace.model.test.framework.BuildServerMock
import org.jetbrains.bsp.protocol.TaskGroupId
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.minutes

@BazelTestApplication
class PythonImportsWithoutDirectSourcesTest {
  private val testBazel by testBazelProjectFixture()

  @Test
  fun `indexes workspace sources under import root of Python target without direct srcs`(): Unit = timeoutRunBlocking(timeout = 1.minutes) {
    val initRelativePath = "withImports/src/lib/foo/__init__.py"
    val fooRelativePath = "withImports/src/lib/foo/foo.py"
    testBazel.writeFile(initRelativePath, "")
    testBazel.writeFile(fooRelativePath, "def foo():\n    pass\n")
    val fooPath = testBazel.workspaceRoot.resolve(fooRelativePath)

    val info = testBazel.bazelInfo
    val server = object : BuildServerMock() {
      override val bazelInfo: BazelInfo = info
    }
    val languagePlugin = PythonLanguagePlugin()
    val pyLibraryKind = TargetKind(
      kind = "py_library",
      ruleType = RuleType.LIBRARY,
      languageClasses = setOf(PythonLanguageClass.PYTHON),
    )

    val pureLibInfo = IntellijIdeInfo.TargetIdeInfo.newBuilder()
      .setKey(IntellijIdeInfo.TargetKey.newBuilder().setLabel("@@//withImports:pure_lib"))
      .addAllSrcs(listOf(workspaceArtifact(initRelativePath), workspaceArtifact(fooRelativePath)))
      .setPythonTargetInfo(IntellijIdeInfo.PythonTargetInfo.newBuilder())
      .build()
    val pureLibData = languagePlugin.mapBuildTargetData(server, pureLibInfo)
    val pureLibTarget = buildTarget("@@//withImports:pure_lib", pyLibraryKind) {
      srcs(initRelativePath, fooRelativePath)
      data(*pureLibData.toTypedArray())
    }

    val importsOnlyLibInfo = IntellijIdeInfo.TargetIdeInfo.newBuilder()
      .setKey(IntellijIdeInfo.TargetKey.newBuilder().setLabel("@@//withImports:lib"))
      .setPythonTargetInfo(
        IntellijIdeInfo.PythonTargetInfo.newBuilder()
          .addAllImports(listOf("src")),
      )
      .build()
    val importsOnlyLibData = languagePlugin.mapBuildTargetData(server, importsOnlyLibInfo)
    val importsOnlyLibTarget = buildTarget("@@//withImports:lib", pyLibraryKind) {
      deps("@@//withImports:pure_lib")
      data(*importsOnlyLibData.toTypedArray())
    }

    val targets = listOf(pureLibTarget, importsOnlyLibTarget)
    val snapshot = WorkspaceSnapshotBuilder.build(
      project = testBazel.project,
      projectView = ProjectView.EMPTY,
      repoMapping = RepoMappingDisabled,
      bazelInfo = info,
      resolved = BazelResolvedWorkspace(
        workspaceName = null,
        repoMapping = RepoMappingDisabled,
        rootTargets = targets.map { it.key }.toSet(),
        targets = targets,
        configurations = emptyMap(),
      ),
    )

    testBazel.buildServer(server)
    val diff = MutableEntityStorage.create()
    reportSequentialProgress { reporter ->
      val helper = WorkspaceImporterHelper(
        project = testBazel.project,
        taskConsole = testBazel.project.syncConsole,
        progressReporter = reporter,
        builder = diff,
        outputResolver = server.outputResolver,
        outputParser = server.outputParser,
        outFileHardLinks = server.outFileHardLinks,
        capabilities = WorkspaceEnvironmentCapabilities(supportSdkTable = false),
        server = server,
      )
      helper.invoke(reporter, snapshot, TaskGroupId.EMPTY.task("test"))
      helper.invokeLate(reporter, snapshot, TaskGroupId.EMPTY.task("test"))
    }

    testBazel.project.findBazelPythonShortestQualifiedName(fooPath) shouldBe "lib.foo.foo"

    val resolved = readAction {
      val context = PyQualifiedNameResolveContextImpl(PsiManager.getInstance(testBazel.project), null, null, null)
      BazelPyImportResolver().resolveImportReference(QualifiedName.fromComponents("lib", "foo", "foo"), context, false)
    }
    resolved.shouldNotBeNull()
    resolved.shouldBeInstanceOf<PyFile>()
    resolved.virtualFile.toNioPath() shouldBe fooPath
  }

  private fun workspaceArtifact(relativePath: String): ArtifactLocation = ArtifactLocation.newBuilder()
    .setRelativePath(relativePath)
    .setIsSource(true)
    .build()
}
