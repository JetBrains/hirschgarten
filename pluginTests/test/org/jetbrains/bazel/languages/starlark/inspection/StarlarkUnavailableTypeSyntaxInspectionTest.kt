package org.jetbrains.bazel.languages.starlark.inspection

import org.jetbrains.bazel.commons.BazelRelease
import org.jetbrains.bazel.commons.StarlarkTypeSemantics
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.jetbrains.bazel.test.framework.testBazel
import org.jetbrains.bazel.test.framework.testproject.sync
import org.jetbrains.bazel.test.framework.testproject.writeFile
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@BazelTestApplication
class StarlarkUnavailableTypeSyntaxInspectionTest {
  private val myFixture by bazelCodeInsightFixture(testDataDir = "starlark/inspection", release = typedRelease)

  private val descriptionNotBzlFile = description(StarlarkBundle.message("inspection.description.type.syntax.not.available.cause.file"))
  private val descriptionFlagOff = description(StarlarkBundle.message("inspection.description.type.syntax.not.available.cause.flag"))
  private val descriptionPathNotAllowed = description(StarlarkBundle.message("inspection.description.type.syntax.not.available.cause.path"))

  private fun description(cause: String) = StarlarkBundle.message("inspection.description.type.syntax.not.available", cause)

  private fun descriptionUnsupportedRelease(version: String) =
    description(StarlarkBundle.message("inspection.description.type.syntax.not.available.cause.version", version))

  @BeforeEach
  fun beforeEach() {
    myFixture.enableInspections(StarlarkUnavailableTypeSyntaxInspection())
  }

  @Test
  fun `type syntax in bzl file before the first sync should not be highlighted`() {
    val file = myFixture.configureByText(
      "test.bzl",
      """
      type Names = list[str]
      x: int = 1
      """.trimIndent(),
    ).virtualFile

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `type syntax in bzl file of typed Bazel should not be highlighted`() {
    myFixture.testBazel.sync { release(typedRelease) }
    myFixture.configureByText(
      "test.bzl",
      """
      type Names = list[str]
      x: int = 1
      y = ...

      def f[T](a: T) -> T:
        return a
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `type syntax in BUILD file should be highlighted`() {
    myFixture.configureByText(
      "BUILD",
      """
      x<error descr="$descriptionNotBzlFile">: int</error> = 1
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `type syntax in bzl file of Bazel 8 should be highlighted`() {
    myFixture.testBazel.sync { release(BazelRelease(8, 4)) }
    val description = descriptionUnsupportedRelease("8.4.0")
    configureUntyped(
      "test.bzl",
      """
      <error descr="$description">type Names = list[str]</error>
      x<error descr="$description">: int</error> = 1

      def f<error descr="$description">[T]</error>(a<error descr="$description">: T</error>) <error descr="$description">-> T</error>:
        return a
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `type syntax with the type syntax flag off should be highlighted`() {
    myFixture.testBazel.sync {
      release(typedRelease)
      starlarkTypes(StarlarkTypeSemantics.default(typedRelease).copy(isTypeSyntaxEnabled = false))
    }
    configureUntyped(
      "test.bzl",
      """
      x<error descr="$descriptionFlagOff">: int</error> = 1
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `type syntax outside the allowed paths should be highlighted`() {
    myFixture.testBazel.writeFile("untyped/BUILD")
    myFixture.testBazel.sync {
      release(typedRelease)
      starlarkTypes(StarlarkTypeSemantics.default(typedRelease).copy(typesAllowedPaths = listOf("//typed")))
    }
    configureUntyped(
      "untyped/defs.bzl",
      """
      x<error descr="$descriptionPathNotAllowed">: int</error> = 1
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `type syntax in a file without a package should be highlighted when paths are allowed`() {
    myFixture.testBazel.sync {
      release(typedRelease)
      starlarkTypes(StarlarkTypeSemantics.default(typedRelease).copy(typesAllowedPaths = listOf("//typed")))
    }
    configureUntyped(
      "nopackage/defs.bzl",
      """
      x<error descr="$descriptionPathNotAllowed">: int</error> = 1
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `type alias with type parameters should be highlighted once`() {
    myFixture.configureByText(
      "BUILD",
      """
      <error descr="$descriptionNotBzlFile">type Pair[K, V] = tuple[K, V]</error>
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `ellipsis should be highlighted only outside reported type syntax`() {
    myFixture.configureByText(
      "BUILD",
      """
      x = <error descr="$descriptionNotBzlFile">...</error>
      y<error descr="$descriptionNotBzlFile">: tuple[int, ...]</error> = (1, 2)
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  private fun configureUntyped(relativePath: String, text: String) {
    val file = myFixture.testBazel.writeFile(relativePath, text)
    myFixture.configureFromExistingVirtualFile(file)
  }

  private companion object {
    val typedRelease = BazelRelease(9)
  }
}
