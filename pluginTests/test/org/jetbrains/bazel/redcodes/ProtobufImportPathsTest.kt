package org.jetbrains.bazel.redcodes

import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.protobuf.lang.resolve.PbFileResolver
import com.intellij.psi.PsiManager
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelSyncCodeInsightFixture
import org.jetbrains.bazel.test.framework.checkHighlighting
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.nio.file.Path

@BazelTestApplication
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ProtobufImportPathsTest {
  private val fixture by bazelSyncCodeInsightFixture("redcodes/protobuf_import_paths")

  @Test
  fun testProtoHighlighting() = runBlocking(Dispatchers.Default) {
    withContext(Dispatchers.EDT) {
      fixture.checkHighlighting("app/app.proto")
      fixture.checkHighlighting("app1/app.proto")
      fixture.checkHighlighting("app2/app.proto")
    }
  }

  @Test
  fun testVirtualImportsResolveToWorkspaceSources() = runBlocking(Dispatchers.Default) {
    resolveImport("foo/stripped.proto", from = "app/app.proto") shouldBe workspacePath("stripped/src/foo/stripped.proto").toString()
    resolveImport("ppp/bar/prefixed.proto", from = "app/app.proto") shouldBe workspacePath("stripped/src/bar/prefixed.proto").toString()
  }

  @Test
  fun testEachImporterResolvesToItsDependency() = runBlocking(Dispatchers.Default) {
    resolveImport("api/service.proto", from = "app1/app.proto") shouldBe workspacePath("v1/service.proto").toString()
    resolveImport("api/service.proto", from = "app2/app.proto") shouldBe workspacePath("v2/service.proto").toString()
  }

  private suspend fun resolveImport(importPath: String, from: String): String {
    val file = LocalFileSystem.getInstance()
      .refreshAndFindFileByNioFile(workspacePath(from))
      .shouldNotBeNull()
    return readAction {
      val psiFile = PsiManager.getInstance(fixture.project).findFile(file)
        .shouldNotBeNull()
      PbFileResolver.findFilesForContext(importPath, psiFile)
        .single().virtualFile.toNioPath().toRealPath().toString()
    }
  }

  private fun workspacePath(relativePath: String): Path = Path.of(fixture.tempDirPath).resolve(relativePath).toRealPath()
}
