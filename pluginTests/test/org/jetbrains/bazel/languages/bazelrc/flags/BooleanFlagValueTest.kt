package org.jetbrains.bazel.languages.bazelrc.flags

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class BooleanFlagValueTest {
  private val flag = KnownFlags.runValidations

  @Test
  fun `bare and negated forms set the value`() {
    flag.valueOf("--run_validations") shouldBe true
    flag.valueOf("--norun_validations") shouldBe false
  }

  @Test
  fun `explicit values follow the Bazel boolean converter`() {
    listOf("true", "1", "yes", "t", "y", "TRUE", "Yes").forEach { flag.valueOf("--run_validations=$it") shouldBe true }
    listOf("false", "0", "no", "f", "n", "FALSE", "No").forEach { flag.valueOf("--run_validations=$it") shouldBe false }
    flag.valueOf("--run_validations=maybe") shouldBe null
  }

  @Test
  fun `old name sets the value`() {
    flag.valueOf("--experimental_run_validations") shouldBe true
    flag.valueOf("--noexperimental_run_validations") shouldBe false
  }

  @Test
  fun `other flags do not set the value`() {
    flag.valueOf("--run_validations_extra") shouldBe null
    flag.valueOf("--keep_going") shouldBe null
  }

  @Test
  fun `last argument wins`() {
    flag.lastValueIn(listOf("--norun_validations", "--keep_going", "--run_validations")) shouldBe true
    flag.lastValueIn(listOf("--run_validations", "--run_validations=no")) shouldBe false
    flag.lastValueIn(listOf("--keep_going")) shouldBe null
  }
}
