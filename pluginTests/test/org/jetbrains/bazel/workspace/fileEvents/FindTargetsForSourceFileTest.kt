package org.jetbrains.bazel.workspace.fileEvents

import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.vfs.VirtualFile
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.languages.starlark.utils.StarlarkSrcsListEval
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.testproject.testBazelProjectFixture
import org.jetbrains.bazel.test.framework.testproject.writeFile
import org.junit.jupiter.api.Test

@BazelTestApplication
class FindTargetsForSourceFileTest {
  private val testBazel by testBazelProjectFixture()

  private val project get() = testBazel.project

  @Test
  fun `returns target when srcs is a string literal matching the file`() {
    addBuildFile("pkg", """java_library(name = "lib", srcs = "Foo.kt")""")
    val source = testBazel.writeFile("pkg/Foo.kt")

    findTargets(source) shouldBe listOf("@//pkg:lib")
  }

  @Test
  fun `returns target when srcs is a glob matching the file`() {
    addBuildFile("pkg", """java_library(name = "lib", srcs = glob(["**/*.kt"]))""")
    val source = testBazel.writeFile("pkg/sub/Foo.kt")

    findTargets(source) shouldBe listOf("@//pkg:lib")
  }

  @Test
  fun `returns target when srcs list contains the file`() {
    addBuildFile("pkg", """java_library(name = "lib", srcs = ["Foo.kt", "Bar.kt"])""")
    val source = testBazel.writeFile("pkg/Bar.kt")

    findTargets(source) shouldBe listOf("@//pkg:lib")
  }

  @Test
  fun `returns empty list when the call is assigned`() {
    addBuildFile("pkg", """unused = java_library(name = "lib", srcs = ["Foo.kt"])""")
    val source = testBazel.writeFile("pkg/Foo.kt")

    findTargets(source).shouldBeEmpty()
  }

  @Test
  fun `returns every target whose srcs match`() {
    addBuildFile(
      "pkg",
      """
      |java_library(name = "alpha", srcs = glob(["*.kt"]))
      |java_library(name = "beta", srcs = ["Foo.kt"])
      |java_library(name = "gamma", srcs = ["Other.kt"])
      """.trimMargin(),
    )
    val source = testBazel.writeFile("pkg/Foo.kt")

    findTargets(source) shouldContainExactlyInAnyOrder listOf("@//pkg:alpha", "@//pkg:beta")
  }

  @Test
  fun `returns empty list when no target srcs match`() {
    addBuildFile("pkg", """java_library(name = "lib", srcs = "Other.kt")""")
    val source = testBazel.writeFile("pkg/Foo.kt")

    findTargets(source).shouldBeEmpty()
  }

  @Test
  fun `returns target with Resources kind when resources is a string literal matching the file`() {
    addBuildFile("pkg", """java_library(name = "lib", resources = "Foo.kt")""")
    val source = testBazel.writeFile("pkg/Foo.kt")

    findTargetsWithKinds(source) shouldBe mapOf("@//pkg:lib" to setOf(StarlarkSrcsListEval.Kind.Resources))
  }

  @Test
  fun `returns target with Resources kind when resources is a glob matching the file`() {
    addBuildFile("pkg", """java_library(name = "lib", resources = glob(["**/*.kt"]))""")
    val source = testBazel.writeFile("pkg/sub/Foo.kt")

    findTargetsWithKinds(source) shouldBe mapOf("@//pkg:lib" to setOf(StarlarkSrcsListEval.Kind.Resources))
  }

  @Test
  fun `returns target with Resources kind when resources list contains the file`() {
    addBuildFile("pkg", """java_library(name = "lib", resources = ["Foo.kt", "Bar.kt"])""")
    val source = testBazel.writeFile("pkg/Bar.kt")

    findTargetsWithKinds(source) shouldBe mapOf("@//pkg:lib" to setOf(StarlarkSrcsListEval.Kind.Resources))
  }

  @Test
  fun `returns empty list when no target resources match`() {
    addBuildFile("pkg", """java_library(name = "lib", resources = "Other.kt")""")
    val source = testBazel.writeFile("pkg/Foo.kt")

    findTargetsWithKinds(source) shouldBe emptyMap()
  }

  @Test
  fun `reports both Srcs and Resources when the file matches both arguments`() {
    addBuildFile("pkg", """java_library(name = "lib", srcs = "Foo.kt", resources = "Foo.kt")""")
    val source = testBazel.writeFile("pkg/Foo.kt")

    findTargetsWithKinds(source) shouldBe
      mapOf("@//pkg:lib" to setOf(StarlarkSrcsListEval.Kind.Srcs, StarlarkSrcsListEval.Kind.Resources))
  }

  @Test
  fun `returns empty list when no BUILD file between file and repo root`() {
    val source = testBazel.writeFile("pkg/Foo.kt")

    findTargets(source).shouldBeEmpty()
  }

  @Test
  fun `picks the nearer BUILD file when BUILD files exist at multiple levels`() {
    addBuildFile("outer", """java_library(name = "outer", srcs = glob(["**/*.kt"]))""")
    addBuildFile("outer/inner", """java_library(name = "inner", srcs = "Foo.kt")""")
    val source = testBazel.writeFile("outer/inner/Foo.kt")

    findTargets(source) shouldBe listOf("@//outer/inner:inner")
  }

  @Test
  fun `does not descend into nested BUILD files when the source is above them`() {
    addBuildFile("outer", """java_library(name = "outer", srcs = "Foo.kt")""")
    addBuildFile("outer/inner", """java_library(name = "inner", srcs = "Bar.kt")""")
    val source = testBazel.writeFile("outer/Foo.kt")

    findTargets(source) shouldBe listOf("@//outer:outer")
  }

  @Test
  fun `relative path is computed against BUILD's directory not repo root`() {
    addBuildFile("outer", """java_library(name = "lib", srcs = "sub/Foo.kt")""")
    val source = testBazel.writeFile("outer/sub/Foo.kt")

    findTargets(source) shouldBe listOf("@//outer:lib")
  }

  private fun addBuildFile(relativeDir: String, content: String) {
    testBazel.writeFile("$relativeDir/BUILD.bazel", content.trimIndent())
  }

  private fun findTargets(file: VirtualFile): List<String> =
    runReadActionBlocking {
      StarlarkSrcsListEval(project).findTargetsForSourceFile(file).map {it.key.toString()}
    }

  private fun findTargetsWithKinds(file: VirtualFile): Map<String, Set<StarlarkSrcsListEval.Kind>> =
    runReadActionBlocking {
      StarlarkSrcsListEval(project).findTargetsForSourceFile(file)
        .mapKeys { it.key.toString() }
        .mapValues { it.value.toSet() }
    }
}
