package org.jetbrains.bazel.languages.starlark.parser

import com.intellij.testFramework.junit5.TestApplication
import com.intellij.testFramework.junit5.fixture.projectFixture
import org.jetbrains.bazel.languages.starlark.fixtures.starlarkParsingFixture
import org.junit.jupiter.api.Test

@TestApplication
class StarlarkParsingTypesTest {
  companion object {
    private val project = projectFixture()
  }

  private val parsing by starlarkParsingFixture(project, "types")

  @Test
  fun testAnnotationWithoutType() = parsing.doTest(true)

  @Test
  fun testCastAndIsInstance() = parsing.doTest(true)

  @Test
  fun testEllipsis() = parsing.doTest(true)

  @Test
  fun testParameterAnnotations() = parsing.doTest(true)

  @Test
  fun testVariableAnnotations() = parsing.doTest(true)

  @Test
  fun testVariableAnnotationWithoutType() = parsing.doTest(true)

  @Test
  fun testTypeAlias() = parsing.doTest(true)

  @Test
  fun testTypeParameters() = parsing.doTest(true)
}
