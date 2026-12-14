package org.jetbrains.bazel.languages.starlark.findusages

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.readAction
import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.psi.PsiReference
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.testFramework.common.timeoutRunBlocking
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldBeSingleton
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.junit.jupiter.api.Test

@BazelTestApplication
class StarlarkFileFindUsagesTest {
  private val myFixture by bazelCodeInsightFixture(testDataDir = "starlark/findusages")

  @Test
  fun `should find usage for java file`() {
    val javaFile =
      myFixture.addFileToProject(
        "com/example/MyClass.java",
        """
        package com.example;
        public class MyClass {}
        """.trimIndent(),
      )

    myFixture.configureByText(
      "BUILD",
      """
      java_binary(
          name = "test_example",
          srcs = ["com/example/MyClass.java"]
      )
      """.trimIndent(),
    )

    val usages = timeoutRunBlocking { readAction { myFixture.findUsages(javaFile).mapNotNull { it.element?.text } } }
    usages.shouldContain(
      """
      "com/example/MyClass.java"
      """.trimIndent()
    )
  }

  @Test
  fun `should find usage for kotlin file`() {
    val ktFile =
      myFixture.addFileToProject(
        "com/example/MyClass.kt",
        """
        package com.example
        class MyClass
        """.trimIndent(),
      )

    myFixture.configureByText(
      "BUILD",
      """
      java_binary(
          name = "test_example",
          srcs = ["com/example/MyClass.kt"]
      )
      """.trimIndent(),
    )

    val usages = timeoutRunBlocking { readAction { myFixture.findUsages(ktFile).mapNotNull { it.element?.text } } }
    usages.shouldContain(
      """
      "com/example/MyClass.kt"
      """.trimIndent()
    )
  }

  @Test
  fun `should find usage for file in matching glob pattern`() {
    val ktFile =
      myFixture.addFileToProject(
        "com/example/MyClass.kt",
        """
        package com.example
        class MyClass
        """.trimIndent(),
      )

    myFixture.configureByText(
      "BUILD",
      """
      java_binary(
          name = "test_example",
          srcs = glob(["**/*.kt"]),
          main_class = "com.example.MyClass",
      )
      """.trimIndent(),
    )

    val usages = timeoutRunBlocking { readAction { myFixture.findUsages(ktFile).mapNotNull { it.element?.text } } }
    usages.shouldContainExactly("\"**/*.kt\"")
  }

  @Test
  fun `should find usage for file in glob with an empty pattern`() {
    val ktFile =
      myFixture.addFileToProject(
        "com/example/MyClass.kt",
        """
        package com.example
        class MyClass
        """.trimIndent(),
      )

    myFixture.configureByText(
      "BUILD",
      """
      java_binary(
          name = "test_example",
          srcs = glob(["", "**/*.kt"]),
          main_class = "com.example.MyClass",
      )
      """.trimIndent(),
    )

    val usages = timeoutRunBlocking { readAction { myFixture.findUsages(ktFile).mapNotNull { it.element?.text } } }
    usages.shouldContainExactly("\"**/*.kt\"")
  }

  @Test
  fun `should not find usage for file in unmatching glob pattern`() {
    val ktFile =
      myFixture.addFileToProject(
        "com/example/MyClass.kt",
        """
        package com.example
        class MyClass
        """.trimIndent(),
      )

    myFixture.configureByText(
      "BUILD",
      """
      java_binary(
          name = "test_example",
          srcs = glob(["**/*.java"]),
          main_class = "com.example.MyClass",
      )
      """.trimIndent(),
    )

    val usages = timeoutRunBlocking { readAction { myFixture.findUsages(ktFile) } }
    usages.shouldBeEmpty()
  }

  @Test
  fun `should not find usage for file in glob if excluded by the positional argument`() {
    val ktFile =
      myFixture.addFileToProject(
        "com/example/MyClass.kt",
        """
        package com.example
        class MyClass
        """.trimIndent(),
      )

    myFixture.configureByText(
      "BUILD",
      """
      java_binary(
          name = "test_example",
          srcs = glob(["**/*.kt"], ["**/MyClass.kt"]),
          main_class = "com.example.MyClass",
      )
      """.trimIndent(),
    )

    val usages = timeoutRunBlocking { readAction { myFixture.findUsages(ktFile) } }
    usages.shouldBeEmpty()
  }

  @Test
  fun `should not find usage for file in glob if excluded`() {
    val ktFile =
      myFixture.addFileToProject(
        "com/example/MyClass.kt",
        """
        package com.example
        class MyClass
        """.trimIndent(),
      )

    myFixture.configureByText(
      "BUILD",
      """
      java_binary(
          name = "test_example",
          srcs = glob(include = ["**/*"], exclude = ["**/*.kt"]),
          main_class = "com.example.MyClass",
      )
      """.trimIndent(),
    )

    val usages = timeoutRunBlocking { readAction { myFixture.findUsages(ktFile) } }
    usages.shouldBeEmpty()
  }

  @Test
  fun `should find usage for file in glob exclude path without wildcard`() {
    val ktFile = myFixture.addFileToProject("com/example/MyClass.kt", "")

    myFixture.configureByText(
      "BUILD",
      """
      java_binary(
          name = "test_example",
          srcs = glob(["**/*.kt"], exclude = ["com/example/MyClass.kt"]),
      )
      """.trimIndent(),
    )

    val usages = timeoutRunBlocking { readAction { myFixture.findUsages(ktFile).mapNotNull { it.element?.text } } }
    usages.shouldContainExactly("\"com/example/MyClass.kt\"")
  }

  @Test
  fun `should respect local search scope and not return references from other files`() {
    myFixture.addFileToProject("MODULE.bazel", "")
    val javaFile = myFixture.addFileToProject(
      "com/example/MyClass.java",
      """
        package com.example;
        public class MyClass {}
        """.trimIndent(),
    )
    val buildFile1 = myFixture.addFileToProject(
      "BUILD",
      """
        java_binary(
            name = "target1",
            srcs = ["com/example/MyClass.java"],
        )
        """.trimIndent(),
    )
    myFixture.addFileToProject(
      "other/BUILD",
      """
      java_binary(
          name = "target2",
          srcs = ["//:com/example/MyClass.java"],
      )
      """.trimIndent(),
    )
    val usages = runReadActionBlocking {
      val localScope = LocalSearchScope(buildFile1)
      ReferencesSearch.search(javaFile, localScope).findAll()
    }
    runReadActionBlocking {
      usages.shouldBeSingleton { it.element.containingFile shouldBe buildFile1.containingFile }
    }
  }
}
