package org.jetbrains.bazel.protobuf

import com.google.devtools.intellij.aspect.Common.ArtifactLocation
import com.google.devtools.intellij.ideinfo.IntellijIdeInfo.Dependency
import com.google.devtools.intellij.ideinfo.IntellijIdeInfo.ProtobufSourceMapping
import com.google.devtools.intellij.ideinfo.IntellijIdeInfo.ProtobufTargetInfo
import com.google.devtools.intellij.ideinfo.IntellijIdeInfo.TargetIdeInfo
import com.google.devtools.intellij.ideinfo.IntellijIdeInfo.TargetKey
import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.protobuf.ide.settings.PbProjectSettings
import com.intellij.protobuf.lang.psi.PbMessageDefinition
import com.intellij.protobuf.lang.resolve.FileResolveProvider
import com.intellij.protobuf.lang.resolve.FileResolveProvider.ChildEntry
import com.intellij.protobuf.lang.resolve.PbFileResolver
import com.intellij.psi.PsiManager
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldHaveAtMostSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.jetbrains.bazel.test.framework.completeBasicLookupStrings
import org.jetbrains.bazel.test.framework.testBazel
import org.jetbrains.bazel.test.framework.testproject.aspectSyncServer
import org.jetbrains.bazel.test.framework.testproject.bazelInfo
import org.jetbrains.bazel.test.framework.testproject.outputBase
import org.jetbrains.bazel.test.framework.testproject.runProjectSync
import org.jetbrains.bazel.test.framework.testproject.targetIdeInfo
import org.jetbrains.bazel.test.framework.testproject.workspaceRoot
import org.jetbrains.bazel.test.framework.testproject.writeFile
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories

@BazelTestApplication
class BazelProtobufTest {
  private val myFixture by bazelCodeInsightFixture()
  private val testBazel get() = myFixture.testBazel
  private val project get() = myFixture.project
  private val externalRoot: Path get() = testBazel.outputBase.resolve("external/protobuf+/src")

  @Test
  fun `imports resolve against the dependencies of the importing file, then against the whole workspace`() {
    sync()

    assertSoftly {
      resolve("common/common.proto") shouldBe workspace("common/common.proto")
      resolve("ppp/foo/bar.proto") shouldBe workspace("pkg/stripped/foo/bar.proto")
      resolve("a/common.proto") shouldBe workspace("multi/a/common.proto")
      resolve("b/common.proto") shouldBe workspace("multi/b/common.proto")

      resolve("google/protobuf/timestamp.proto") shouldBe externalRoot.resolve("google/protobuf/timestamp.proto")
      resolve("linked/real.proto") shouldBe workspace("linked/real.proto") // no srcs file: through symlink
      resolve("dup/generated.proto") shouldBe workspace("source/generated.proto") // a source file wins over a generated file
      resolve("dup/label.proto") shouldBe workspace("first/label.proto") // then first target by label
      resolve("foo/a.proto") shouldBe workspace("prefix/a.proto") // srcs file, also when a longer path suffix matches another file
      resolve("foo/foo/a.proto") shouldBe workspace("prefix/foo/a.proto")

      resolve("api/service.proto", from = "app1/app.proto") shouldBe workspace("v1/service.proto")
      resolve("api/service.proto", from = "app2/app.proto") shouldBe workspace("v2/service.proto")
      resolve("lib/lib.proto", from = "app3/app.proto") shouldBe workspace("lib/lib.proto") // transitive
      resolve("api/service.proto", from = "diamond/app.proto") shouldBe workspace("v1/service.proto") // nearest dependency
      resolve("api/service.proto", from = "shared/shared.proto") shouldBe workspace("v2/service.proto") // two owning targets
      resolve("lib/lib.proto", from = "outside/app.proto") shouldBe null // not a dependency, as in bazel
      resolve("api/service.proto", from = "loose/loose.proto") shouldBe workspace("v1/service.proto") // no target
    }
  }

  @Test
  fun `file without target also resolves imports through the protobuf settings, a file of a target does not`() {
    sync()

    assertSoftly {
      PbProjectSettings.getInstance(project).isIncludeProtoDirectories shouldBe true
      PbProjectSettings.getInstance(project).isIncludeContentRoots shouldBe true
      resolve("extra/extra.proto", from = "loose/loose.proto") shouldBe workspace("loose/proto/extra/extra.proto")
      resolve("extra/extra.proto", from = "app1/app.proto") shouldBe null
      childEntries("", from = "loose/loose.proto") shouldContain ChildEntry.directory("extra")
      childEntries("", from = "app1/app.proto") shouldNotContain ChildEntry.directory("extra")
    }
  }

  @Test
  fun `completion offers the import paths of the dependencies of the importing file`() {
    sync()

    assertSoftly {
      childEntries("", from = "app1/app.proto") shouldContain ChildEntry.directory("api")
      childEntries("", from = "app1/app.proto") shouldNotContain ChildEntry.directory("lib")
      childEntries("api", from = "app1/app.proto") shouldBe listOf(ChildEntry.file("service.proto"))
      childEntries("", from = "app3/app.proto") shouldContain ChildEntry.directory("lib") // transitive
      childEntries("", from = "outside/app.proto") shouldNotContain ChildEntry.directory("api")
      childEntries("", from = "outside/app.proto") shouldNotContain ChildEntry.directory("lib")
      childEntries("", from = "loose/loose.proto") shouldContainAll listOf(ChildEntry.directory("api"), ChildEntry.directory("lib")) // no target
    }
  }

  @Test
  fun `completion, descriptor, indexing and find usages use the Bazel protos`() {
    sync()

    assertSoftly {
      myFixture.configureByText("complete.proto", "syntax = \"proto3\";\nimport \"pp<caret>\";\n")
      myFixture.completeBasicLookupStrings() shouldContain "ppp/"

      val provider = FileResolveProvider.EP_NAME.getExtensions(project)
        .single { it.javaClass.simpleName == "BazelProtobufFileResolveProvider" }
      provider.getDescriptorFile(project)?.toNioPath() shouldBe externalRoot.resolve("google/protobuf/descriptor.proto")

      val timestamp = file(externalRoot.resolve("google/protobuf/timestamp.proto"))
      val usages = runReadActionBlocking {
        ProjectFileIndex.getInstance(project).isInLibrarySource(timestamp) shouldBe true
        val psiFile = PsiManager.getInstance(project).findFile(timestamp).shouldNotBeNull()
        val message = PsiTreeUtil.findChildOfType(psiFile, PbMessageDefinition::class.java)
        ReferencesSearch.search(message.shouldNotBeNull()).findAll().map { it.element.containingFile.virtualFile.toNioPath() }
      }
      usages shouldContain workspace("app/app.proto")
    }
  }

  private fun sync() {
    val user = { version: String -> "import \"api/service.proto\"; message User { $version.Service s = 1; }" }
    val files = mapOf(
      "common/common.proto" to "package common; message Common {}",
      "pkg/stripped/foo/bar.proto" to "package foo; message Bar {}",
      "app/app.proto" to "import \"common/common.proto\"; import \"ppp/foo/bar.proto\"; import \"google/protobuf/timestamp.proto\";" +
        " message App { common.Common c = 1; foo.Bar b = 2; google.protobuf.Timestamp t = 3; }",
      "v1/service.proto" to "package v1; message Service {}",
      "v2/service.proto" to "package v2; message Service {}",
      "app1/app.proto" to user("v1"), "app2/app.proto" to user("v2"), "diamond/app.proto" to user("v1"),
      "shared/shared.proto" to user("v2"), "loose/loose.proto" to user("v1"),
      "app3/app.proto" to "import \"lib/lib.proto\";", "outside/app.proto" to "import \"lib/lib.proto\";",
    )
    val emptyFiles = listOf(
      "multi/a/common.proto", "multi/b/common.proto", "lib/lib.proto", "mid/mid.proto", "wrap/wrap.proto",
      "linked/real.proto", "source/generated.proto", "first/label.proto", "second/label.proto",
      "prefix/a.proto", "prefix/foo/a.proto", "loose/proto/extra/extra.proto",
    )
    for ((path, text) in files + emptyFiles.associateWith { "" }) {
      testBazel.writeFile(path, "syntax = \"proto3\";\n$text\n")
    }
    val wellKnown = externalRoot.resolve("google/protobuf")
    testBazel.writeFile(wellKnown.resolve("timestamp.proto"), "syntax = \"proto3\";\npackage google.protobuf;\nmessage Timestamp {}\n")
    val descriptor = PbMessageDefinition::class.java.getResource("/include/google/protobuf/descriptor.proto").shouldNotBeNull()
    testBazel.writeFile(wellKnown.resolve("descriptor.proto"), descriptor.readText())
    val link = testBazel.bazelInfo.execRoot.resolve("bazel-out/k8-fastbuild/bin/linked/_virtual_imports/l/linked/real.proto")
    Files.createSymbolicLink(link.apply { parent.createDirectories() }, workspace("linked/real.proto"))
    LocalFileSystem.getInstance().refreshAndFindFileByNioFile(link).shouldNotBeNull()

    testBazel.aspectSyncServer(
      proto("//common:common_proto", "common/common.proto"),
      virtual("//pkg:lib_proto", "pkg/stripped/foo/bar.proto" to "ppp/foo/bar.proto"),
      virtual("//multi:multi_proto", "multi/a/common.proto" to "a/common.proto", "multi/b/common.proto" to "b/common.proto"),
      virtual("//prefix:prefix_proto", "prefix/a.proto" to "foo/a.proto", "prefix/foo/a.proto" to "foo/foo/a.proto"),
      proto("//app:app_proto", "app/app.proto", deps = listOf("//common:common_proto", "//pkg:lib_proto", "@@protobuf+//:timestamp_proto")),
      virtual("@@protobuf+//:timestamp_proto", "src/google/protobuf/timestamp.proto" to "google/protobuf/timestamp.proto", external = true),
      proto("@@protobuf+//:descriptor_proto", "src/google/protobuf/descriptor.proto", "google/protobuf/descriptor.proto", external = true),
      protoLibrary("//linked:l", emptyList(), mapOf("linked/real.proto" to generated("linked/_virtual_imports/l/linked/real.proto"))),
      protoLibrary("//a:generated_proto", emptyList(), mapOf("dup/generated.proto" to generated("a/generated.proto"))),
      proto("//b:source_proto", "source/generated.proto", "dup/generated.proto"),
      proto("//second:label_proto", "second/label.proto", "dup/label.proto"),
      proto("//first:label_proto", "first/label.proto", "dup/label.proto"),
      virtual("//v1:api_proto", "v1/service.proto" to "api/service.proto"),
      virtual("//v2:api_proto", "v2/service.proto" to "api/service.proto"),
      proto("//lib:lib_proto", "lib/lib.proto"),
      proto("//mid:mid_proto", "mid/mid.proto", deps = listOf("//lib:lib_proto")),
      proto("//wrap:wrap_proto", "wrap/wrap.proto", deps = listOf("//v2:api_proto")),
      proto("//app1:app_proto", "app1/app.proto", deps = listOf("//v1:api_proto")),
      proto("//app2:app_proto", "app2/app.proto", deps = listOf("//v2:api_proto")),
      proto("//app3:app_proto", "app3/app.proto", deps = listOf("//mid:mid_proto")),
      proto("//diamond:app_proto", "diamond/app.proto", deps = listOf("//wrap:wrap_proto", "//v1:api_proto")),
      proto("//outside:app_proto", "outside/app.proto"),
      proto("//shared:a_proto", "shared/shared.proto"),
      proto("//shared:b_proto", "shared/shared.proto", deps = listOf("//v2:api_proto")),
      bazelInfo = testBazel.bazelInfo,
    )
    testBazel.runProjectSync()
  }

  private fun resolve(importPath: String, from: String? = null): Path? {
    val context = from?.let { file(workspace(it)) }
    return runReadActionBlocking {
      val psiFile = context?.let { PsiManager.getInstance(project).findFile(it).shouldNotBeNull() }
      val files = if (psiFile == null) {
        PbFileResolver.findFilesInProject(importPath, project)
      }
      else {
        PbFileResolver.findFilesForContext(importPath, psiFile)
      }
      files.map { it.virtualFile.toNioPath() }
    }.shouldHaveAtMostSize(1).singleOrNull()
  }

  private fun childEntries(path: String, from: String): List<ChildEntry> {
    val context = file(workspace(from))
    return runReadActionBlocking {
      val psiFile = PsiManager.getInstance(project).findFile(context).shouldNotBeNull()
      PbFileResolver.getChildNamesForContext(path, psiFile).toList()
    }
  }

  private fun workspace(relativePath: String): Path = testBazel.workspaceRoot.resolve(relativePath)
  private fun file(path: Path): VirtualFile = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path).shouldNotBeNull()

  private companion object {
    fun proto(label: String, src: String, importPath: String = src, deps: List<String> = emptyList(), external: Boolean = false):
      TargetIdeInfo {
      val source = source(src, external)
      return protoLibrary(label, listOf(source), mapOf(importPath to source), deps)
    }

    fun virtual(label: String, vararg sourceToImportPath: Pair<String, String>, external: Boolean = false): TargetIdeInfo {
      val root = if (external) {
        "external/protobuf+"
      }
      else {
        sourceToImportPath.first().first.substringBefore('/')
      }
      val name = label.substringAfter(':')
      val mappings = sourceToImportPath.associate { (_, path) -> path to generated("$root/_virtual_imports/$name/$path") }
      val sourceFiles = sourceToImportPath.associate { (src, path) -> path to source(src, external) }
      return protoLibrary(label, sourceToImportPath.map { source(it.first, external) }, mappings, sourceFiles = sourceFiles)
    }

    fun source(relativePath: String, external: Boolean): ArtifactLocation =
      ArtifactLocation.newBuilder().setRelativePath(relativePath).setIsSource(true)
        .apply {
          if (external) {
            setRootPath("external/protobuf+")
            setIsExternal(true)
          }
        }
        .build()

    fun generated(relativePath: String): ArtifactLocation =
      ArtifactLocation.newBuilder()
        .setRootPath("bazel-out/k8-fastbuild/bin")
        .setRelativePath(relativePath)
        .setIsSource(false)
        .build()

    fun protoLibrary(
      label: String,
      srcs: List<ArtifactLocation>,
      mappings: Map<String, ArtifactLocation>,
      deps: List<String> = listOf(),
      sourceFiles: Map<String, ArtifactLocation> = emptyMap(),
    ): TargetIdeInfo {
      val protoInfo = ProtobufTargetInfo.newBuilder()
      mappings.forEach { (p, f) ->
        val mapping = ProtobufSourceMapping.newBuilder().setImportPath(p).setProtoFile(f)
        sourceFiles[p]?.let { mapping.setSourceFile(it) }
        protoInfo.addSourceMappings(mapping)
      }
      return targetIdeInfo(label, "proto_library").toBuilder()
        .addAllSrcs(srcs)
        .addAllDeps(deps.map { Dependency.newBuilder().setTarget(TargetKey.newBuilder().setLabel(it)).build() })
        .setProtobufTargetInfo(protoInfo)
        .build()
    }
  }
}
