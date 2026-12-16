package org.jetbrains.bazel.workspace.importer

import com.intellij.openapi.Disposable
import com.intellij.openapi.util.registry.Registry
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.platform.workspace.jps.entities.SourceRootTypeId
import com.intellij.testFramework.junit5.TestDisposable
import com.intellij.testFramework.junit5.fixture.tempPathFixture
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import org.jetbrains.bazel.config.BazelFeatureFlags
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.sync.workspace.snapshot.FileToTargetMap
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.testproject.testFileToTargetMap
import org.jetbrains.bazel.workspace.importer.SourceRootBuilder.ResolvedSourceRoot
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.io.path.createParentDirectories
import kotlin.io.path.createSymbolicLinkPointingTo
import kotlin.io.path.deleteExisting

@BazelTestApplication
internal class JavaSourceRootMergerTest {
  private val root by tempPathFixture()

  @TestDisposable
  lateinit var disposable: Disposable

  private val packageRoot: Path
    get() = root.resolve("pkg")

  private val generatedRoot: Path
    get() = root.resolve("bazel-out/bin/pkg")

  @Test
  fun `should merge sources into the deepest common directory`() {
    val file1 = file("pkg/src/main/java/a/File1.java")
    val file2 = file("pkg/src/main/java/b/File2.kt")

    merge(sourceRoot(file1), sourceRoot(file2))
      .shouldContainExactlyInAnyOrder(sourceRoot(packageRoot.resolve("src/main/java")))
  }

  @Test
  fun `should merge a single source without a conventional root into its parent directory`() {
    val file = file("pkg/a/b/File1.java")

    merge(sourceRoot(file))
      .shouldContainExactlyInAnyOrder(sourceRoot(packageRoot.resolve("a/b")))
  }

  @Test
  fun `should merge nested sources into the directory of the outer one`() {
    val file1 = file("pkg/a/File1.java")
    val file2 = file("pkg/a/b/File2.java")

    merge(sourceRoot(file1), sourceRoot(file2))
      .shouldContainExactlyInAnyOrder(sourceRoot(packageRoot.resolve("a")))
  }

  @Test
  fun `should split by subdirectories when the common directory contains a foreign source`() {
    val file1 = file("pkg/src/a/File1.java")
    val file2 = file("pkg/src/b/File2.java")
    file("pkg/src/Foreign.java")

    merge(sourceRoot(file1), sourceRoot(file2))
      .shouldContainExactlyInAnyOrder(sourceRoot(packageRoot.resolve("src/a")), sourceRoot(packageRoot.resolve("src/b")))
  }

  @Test
  fun `should split by subdirectories when the common directory contains a resource of the target`() {
    val file1 = file("pkg/src/main/java/a/File1.java")
    val file2 = file("pkg/src/main/java/b/File2.java")
    val resource = file("pkg/src/main/java/messages/Bundle.properties")

    merge(sourceRoot(file1), sourceRoot(file2), resources = listOf(resource))
      .shouldContainExactlyInAnyOrder(
        sourceRoot(packageRoot.resolve("src/main/java/a")),
        sourceRoot(packageRoot.resolve("src/main/java/b")),
      )
  }

  @Test
  fun `should keep a source next to a resource of the target`() {
    val file = file("pkg/src/main/kotlin/com/example/Module.kt")
    val resource = file("pkg/src/main/kotlin/com/example/Adjacent.properties")

    merge(sourceRoot(file), resources = listOf(resource))
      .shouldContainExactlyInAnyOrder(sourceRoot(file))
  }

  @Test
  fun `should ignore resources of the target outside of the common directory`() {
    val file1 = file("pkg/src/main/java/a/File1.java")
    val file2 = file("pkg/src/main/java/b/File2.java")
    val resource = file("pkg/src/main/resources/messages/Bundle.properties")

    merge(sourceRoot(file1), sourceRoot(file2), resources = listOf(resource))
      .shouldContainExactlyInAnyOrder(sourceRoot(packageRoot.resolve("src/main/java")))
  }

  @Test
  fun `should not merge generated sources into a directory with a resource of the target`() {
    val genFile = file("bazel-out/bin/pkg/a/Gen1.kt")
    val resource = file("bazel-out/bin/pkg/a/generated.properties")

    merge(sourceRoot(genFile, generated = true), resources = listOf(resource))
      .shouldContainExactlyInAnyOrder(sourceRoot(genFile, generated = true))
  }

  @Test
  fun `should not merge sources located directly in the package root`() {
    val file1 = file("pkg/File1.java")
    val file2 = file("pkg/File2.java")

    merge(sourceRoot(file1), sourceRoot(file2))
      .shouldContainExactlyInAnyOrder(sourceRoot(file1), sourceRoot(file2))
  }

  @Test
  fun `should merge nested sources and keep sources located directly in the package root`() {
    val file1 = file("pkg/File1.java")
    val file2 = file("pkg/sub/File2.java")
    val file3 = file("pkg/sub/File3.java")

    merge(sourceRoot(file1), sourceRoot(file2), sourceRoot(file3))
      .shouldContainExactlyInAnyOrder(sourceRoot(file1), sourceRoot(packageRoot.resolve("sub")))
  }

  @Test
  fun `should never merge sources above the package root`() {
    val subPackageRoot = packageRoot.resolve("sub")
    val file = file("pkg/sub/a/File1.java")

    merge(sourceRoot(file), baseDirectory = subPackageRoot)
      .shouldContainExactlyInAnyOrder(sourceRoot(subPackageRoot.resolve("a")))
  }

  @Test
  fun `should keep sources from another package and merge the rest`() {
    val foreignPackageFile = file("other/src/File1.java")
    val file2 = file("pkg/src/File2.java")

    merge(sourceRoot(foreignPackageFile), sourceRoot(file2))
      .shouldContainExactlyInAnyOrder(sourceRoot(foreignPackageFile), sourceRoot(packageRoot.resolve("src")))
  }

  @Test
  fun `should merge sources outside of the project`(@TempDir outsideDir: Path) {
    val outsideFile = outsideDir.resolve("pkg/src/File1.java").createParentDirectories().createFile()

    merge(sourceRoot(outsideFile), baseDirectory = outsideDir.resolve("pkg"))
      .shouldContainExactlyInAnyOrder(sourceRoot(outsideDir.resolve("pkg/src")))
  }

  @Test
  fun `should stop below the directory that contains a foreign source`() {
    val file = file("pkg/src/a/File1.java")
    file("pkg/src/Foreign.java")

    merge(sourceRoot(file))
      .shouldContainExactlyInAnyOrder(sourceRoot(packageRoot.resolve("src/a")))
  }

  @Test
  fun `should consider foreign sources in nested directories`() {
    val file1 = file("pkg/src/a/File1.java")
    val file2 = file("pkg/src/b/File2.java")
    file("pkg/src/b/c/Foreign.kt")

    merge(sourceRoot(file1), sourceRoot(file2))
      .shouldContainExactlyInAnyOrder(sourceRoot(packageRoot.resolve("src/a")), sourceRoot(file2))
  }

  @Test
  fun `should ignore foreign non-JVM files`() {
    val file = file("pkg/a/File1.java")
    file("pkg/a/BUILD")
    file("pkg/a/README.md")

    merge(sourceRoot(file))
      .shouldContainExactlyInAnyOrder(sourceRoot(packageRoot.resolve("a")))
  }

  @Test
  fun `should not merge shared sources and their directories`() {
    val sharedFile = file("pkg/a/Shared.java")
    val file2 = file("pkg/a/File2.java")
    val file3 = file("pkg/b/File3.java")
    val fileToTargets = testFileToTargetMap(mapOf(sharedFile to listOf(targetKey("//pkg:t1"), targetKey("//pkg:t2"))))

    merge(sourceRoot(sharedFile), sourceRoot(file2), sourceRoot(file3), fileToTargets = fileToTargets)
      .shouldContainExactlyInAnyOrder(sourceRoot(sharedFile), sourceRoot(file2), sourceRoot(packageRoot.resolve("b")))
  }

  @Test
  fun `should not consider a source shared when it belongs to the same target several times`() {
    val file = file("pkg/src/File1.java")
    val fileToTargets = testFileToTargetMap(mapOf(file to listOf(targetKey("//pkg:t1"), targetKey("//pkg:t1"))))

    merge(sourceRoot(file), fileToTargets = fileToTargets)
      .shouldContainExactlyInAnyOrder(sourceRoot(packageRoot.resolve("src")))
  }

  @Test
  fun `should merge generated sources into their parent directory`() {
    val genFile1 = file("bazel-out/bin/pkg/a/Gen1.kt")
    val genFile2 = file("bazel-out/bin/pkg/a/Gen2.java")

    merge(sourceRoot(genFile1, generated = true), sourceRoot(genFile2, generated = true))
      .shouldContainExactlyInAnyOrder(sourceRoot(generatedRoot.resolve("a"), generated = true))
  }

  @Test
  fun `should not merge generated sources more than one level up`() {
    val genFile1 = file("bazel-out/bin/pkg/a/Gen1.kt")
    val genFile2 = file("bazel-out/bin/pkg/a/nested/Gen2.kt")

    merge(sourceRoot(genFile1, generated = true), sourceRoot(genFile2, generated = true))
      .shouldContainExactlyInAnyOrder(
        sourceRoot(generatedRoot.resolve("a"), generated = true),
        sourceRoot(generatedRoot.resolve("a/nested"), generated = true),
      )
  }

  @Test
  fun `should keep generated sources next to foreign generated source and still merge real sources`() {
    val file = file("pkg/src/File1.java")
    val genFile = file("bazel-out/bin/pkg/a/Gen1.kt")
    file("bazel-out/bin/pkg/a/Foreign.java")

    merge(sourceRoot(file), sourceRoot(genFile, generated = true))
      .shouldContainExactlyInAnyOrder(sourceRoot(packageRoot.resolve("src")), sourceRoot(genFile, generated = true))
  }

  @Test
  fun `should merge generated sources even when real sources can't be merged`() {
    val sharedFile = file("pkg/src/Shared.java")
    val genFile1 = file("bazel-out/bin/pkg/Gen1.kt")
    val genFile2 = file("bazel-out/bin/pkg/Gen2.kt")
    val fileToTargets = testFileToTargetMap(mapOf(sharedFile to listOf(targetKey("//pkg:t1"), targetKey("//pkg:t2"))))

    merge(
      sourceRoot(sharedFile),
      sourceRoot(genFile1, generated = true),
      sourceRoot(genFile2, generated = true),
      fileToTargets = fileToTargets,
    ).shouldContainExactlyInAnyOrder(sourceRoot(sharedFile), sourceRoot(generatedRoot, generated = true))
  }

  @Test
  fun `should keep directory and non-JVM source roots as is`() {
    val file = file("pkg/src/File1.java")
    val directory = root.resolve("pkg/srcdir").createDirectories()
    val srcJar = file("bazel-out/bin/pkg/ksp.srcjar")
    val resource = file("pkg/src/resource.xml")

    merge(sourceRoot(file), sourceRoot(directory), sourceRoot(srcJar, generated = true), sourceRoot(resource))
      .shouldContainExactlyInAnyOrder(
        sourceRoot(packageRoot.resolve("src")),
        sourceRoot(directory),
        sourceRoot(srcJar, generated = true),
        sourceRoot(resource),
      )
  }

  @Test
  fun `should merge test sources into test root`() {
    val file1 = file("pkg/src/File1.java")
    val file2 = file("pkg/src/File2.java")

    merge(sourceRoot(file1, rootType = JAVA_TEST_SOURCE_ROOT_TYPE), sourceRoot(file2, rootType = JAVA_TEST_SOURCE_ROOT_TYPE))
      .shouldContainExactlyInAnyOrder(sourceRoot(packageRoot.resolve("src"), rootType = JAVA_TEST_SOURCE_ROOT_TYPE))
  }

  @Test
  fun `should prefer test root type on tie`() {
    val file1 = file("pkg/src/File1.java")
    val file2 = file("pkg/src/File2.java")

    merge(sourceRoot(file1, rootType = JAVA_TEST_SOURCE_ROOT_TYPE), sourceRoot(file2))
      .shouldContainExactlyInAnyOrder(sourceRoot(packageRoot.resolve("src"), rootType = JAVA_TEST_SOURCE_ROOT_TYPE))
  }

  @Test
  fun `should prefer the root type of the majority of sources`() {
    val file1 = file("pkg/src/File1.java")
    val file2 = file("pkg/src/File2.java")
    val file3 = file("pkg/src/File3.java")

    merge(sourceRoot(file1, rootType = JAVA_TEST_SOURCE_ROOT_TYPE), sourceRoot(file2), sourceRoot(file3))
      .shouldContainExactlyInAnyOrder(sourceRoot(packageRoot.resolve("src")))
  }

  @Test
  fun `should not merge anything when merging is disabled`() {
    Registry.get(BazelFeatureFlags.MERGE_SOURCE_ROOTS).setValue(false, disposable)
    val file1 = file("pkg/src/File1.java")
    val genFile = file("bazel-out/bin/pkg/Gen1.kt")

    merge(sourceRoot(file1), sourceRoot(genFile, generated = true))
      .shouldContainExactlyInAnyOrder(sourceRoot(file1), sourceRoot(genFile, generated = true))
  }

  @Test
  fun `should merge sources into their conventional root`() {
    val javaRoot = packageRoot.resolve("src/main/java")
    val file = file("pkg/src/main/java/com/example/File1.java")

    merge(sourceRoot(file))
      .shouldContainExactlyInAnyOrder(sourceRoot(javaRoot))
  }

  @Test
  fun `should not find a conventional root in the path of the package root`() {
    val javaRoot = packageRoot.resolve("src/main/java")
    val file = file("pkg/src/main/java/com/example/File1.java")

    merge(sourceRoot(file), baseDirectory = javaRoot)
      .shouldContainExactlyInAnyOrder(sourceRoot(javaRoot.resolve("com/example")))
  }

  @Test
  fun `should not merge sources into a conventional root with a foreign source`() {
    val javaRoot = packageRoot.resolve("src/main/java")
    val file = file("pkg/src/main/java/com/example/File1.java")
    file("pkg/src/main/java/com/other/Foreign.java")

    merge(sourceRoot(file))
      .shouldContainExactlyInAnyOrder(sourceRoot(javaRoot.resolve("com/example")))
  }

  @Test
  fun `should not merge sources into a conventional root with a resource of the target`() {
    val javaRoot = packageRoot.resolve("src/main/java")
    val file = file("pkg/src/main/java/com/example/File1.java")
    val resource = file("pkg/src/main/java/messages/Bundle.properties")

    merge(sourceRoot(file), resources = listOf(resource))
      .shouldContainExactlyInAnyOrder(sourceRoot(javaRoot.resolve("com/example")))
  }

  @Test
  fun `should not merge sources into a conventional root with a BUILD file`() {
    val javaRoot = packageRoot.resolve("src/main/java")
    val file = file("pkg/src/main/java/com/example/File1.java")
    file("pkg/src/main/java/com/other/BUILD")

    merge(sourceRoot(file))
      .shouldContainExactlyInAnyOrder(sourceRoot(javaRoot.resolve("com/example")))
  }

  @Test
  fun `should ignore a foreign source which the VFS still lists after its deletion`() {
    val javaRoot = packageRoot.resolve("src/main/java")
    val file = file("pkg/src/main/java/com/example/File1.java")
    val deleted = file("pkg/src/main/java/com/other/File2.java")
    checkNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(deleted))
    deleted.deleteExisting()
    checkNotNull(LocalFileSystem.getInstance().findFileByNioFile(deleted)) { "the VFS must still list the deleted file" }

    merge(sourceRoot(file))
      .shouldContainExactlyInAnyOrder(sourceRoot(javaRoot))
  }

  @Test
  fun `should not merge sources into a conventional root with a linked BUILD file`() {
    val javaRoot = packageRoot.resolve("src/main/java")
    val file = file("pkg/src/main/java/com/example/File1.java")
    val build = file("defs/nested.BUILD")
    javaRoot.resolve("tools").createDirectories().resolve("BUILD.bazel").createSymbolicLinkPointingTo(build)

    merge(sourceRoot(file))
      .shouldContainExactlyInAnyOrder(sourceRoot(javaRoot.resolve("com/example")))
  }

  @Test
  fun `should not merge sources into a conventional root with a non-JVM source of another target`() {
    val javaRoot = packageRoot.resolve("src/main/java")
    val file = file("pkg/src/main/java/com/example/File1.java")
    val script = file("pkg/src/main/java/tools/script.py")
    val fileToTargets = testFileToTargetMap(mapOf(script to listOf(targetKey("//pkg:tools"))))

    merge(sourceRoot(file), fileToTargets = fileToTargets)
      .shouldContainExactlyInAnyOrder(sourceRoot(javaRoot.resolve("com/example")))
  }

  @Test
  fun `should not consider the own sources of the target foreign in a conventional root`() {
    val javaRoot = packageRoot.resolve("src/main/java")
    val file1 = file("pkg/src/main/java/com/example/File1.java")
    val file2 = file("pkg/src/main/java/org/example/File2.java")
    val fileToTargets = testFileToTargetMap(mapOf(file1 to listOf(targetKey("//pkg:t1")), file2 to listOf(targetKey("//pkg:t1"))))

    merge(sourceRoot(file1), sourceRoot(file2), fileToTargets = fileToTargets)
      .shouldContainExactlyInAnyOrder(sourceRoot(javaRoot))
  }

  @Test
  fun `should merge sources under an outer conventional root into it`() {
    val outerRoot = packageRoot.resolve("src")
    val file1 = file("pkg/src/foo/File1.java")
    val file2 = file("pkg/src/java/com/example/File2.java")

    merge(sourceRoot(file1), sourceRoot(file2))
      .shouldContainExactlyInAnyOrder(sourceRoot(outerRoot))
  }

  @Test
  fun `should not merge other sources into a directory which contains a conventional root`() {
    val javaRoot = packageRoot.resolve("x/java")
    val file1 = file("pkg/x/java/com/example/File1.java")
    val file2 = file("pkg/x/File2.java")
    val file3 = file("pkg/y/File3.java")

    merge(sourceRoot(file1), sourceRoot(file2), sourceRoot(file3))
      .shouldContainExactlyInAnyOrder(sourceRoot(javaRoot), sourceRoot(file2), sourceRoot(packageRoot.resolve("y")))
  }

  @Test
  fun `should never merge sources above a conventional root which can't be used`() {
    val file1 = file("pkg/x/java/com/example/File1.java")
    val file2 = file("pkg/x/File2.java")
    file("pkg/x/java/other/BUILD")

    merge(sourceRoot(file1), sourceRoot(file2))
      .shouldContainExactlyInAnyOrder(sourceRoot(packageRoot.resolve("x/java/com/example")), sourceRoot(file2))
  }

  @Test
  fun `should read the direct subdirectories of the package root and the parents of the generated sources`() {
    val mainFile = file("pkg/src/main/java/a/File1.java")
    val testFile = file("pkg/testSrc/b/File2.kt")
    val genFile = file("bazel-out/bin/pkg/a/Gen1.kt")
    val rootFile = file("pkg/File3.java")
    val otherPackageFile = file("other/File4.java")
    val resource = file("pkg/resources/data.txt")

    JavaSourceRootMerger(FileToTargetMap.EMPTY)
      .directoriesToRead(
        packageRoot,
        listOf(
          sourceRoot(mainFile), sourceRoot(testFile), sourceRoot(genFile, generated = true),
          sourceRoot(rootFile), sourceRoot(otherPackageFile), sourceRoot(resource),
        ),
      )
      .shouldContainExactlyInAnyOrder(packageRoot.resolve("src"), packageRoot.resolve("testSrc"), generatedRoot.resolve("a"))
  }

  @Test
  fun `should read no directory when merging is disabled`() {
    Registry.get(BazelFeatureFlags.MERGE_SOURCE_ROOTS).setValue(false, disposable)
    val file = file("pkg/src/File1.java")

    JavaSourceRootMerger(FileToTargetMap.EMPTY).directoriesToRead(packageRoot, listOf(sourceRoot(file))).shouldBeEmpty()
  }

  private fun merge(
    vararg sourceRoots: ResolvedSourceRoot,
    baseDirectory: Path = packageRoot,
    fileToTargets: FileToTargetMap = FileToTargetMap.EMPTY,
    resources: List<Path> = emptyList(),
  ): List<ResolvedSourceRoot> =
    JavaSourceRootMerger(fileToTargets).merge(baseDirectory, sourceRoots.toList(), resources)

  private fun file(relativePath: String): Path =
    root.resolve(relativePath).createParentDirectories().createFile()

  private fun targetKey(label: String): WorkspaceTargetKey = WorkspaceTargetKey(Label.parse(label))

  private fun sourceRoot(
    path: Path,
    rootType: SourceRootTypeId = JAVA_SOURCE_ROOT_TYPE,
    generated: Boolean = false,
  ): ResolvedSourceRoot = ResolvedSourceRoot(
    sourcePath = path,
    generated = generated,
    rootType = rootType,
  )
}
