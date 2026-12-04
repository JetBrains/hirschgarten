package org.jetbrains.bazel.clion

import com.intellij.testFramework.junit5.TestApplication
import com.jetbrains.cidr.lang.workspace.compiler.OCCompilerId
import com.jetbrains.cidr.lang.workspace.compiler.OCCompilerKind
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.bazel.clion.workspace.CcCompilerKind
import org.jetbrains.bazel.clion.workspace.compilerKindById
import org.junit.jupiter.api.Test

/** The id of a configuration takes the id of the compiler kind, so the kind that the entity stores must keep its id. */
@TestApplication
class CcCompilerKindByIdTest {

  @Test
  fun testEveryKindKeepsItsId() {
    val ids = OCCompilerKind.values().map { it.id }.distinct()
    assertThat(ids).contains(OCCompilerId.CLANG_CL, OCCompilerId.MSVC)

    for (id in ids) {
      assertThat(compilerKindById(id.toString()).id).describedAs("the kind of $id").isEqualTo(id)
    }
  }

  @Test
  fun testKindOfPluginWrapsTheBuiltInKind() {
    assertThat(compilerKindById(OCCompilerId.CLANG.toString())).isSameAs(CcCompilerKind.CLANG)
  }

  @Test
  fun testUnknownIdGivesTheUnknownKind() {
    assertThat(compilerKindById("no-such-compiler").id).isEqualTo(OCCompilerId.UNKNOWN)
  }
}
