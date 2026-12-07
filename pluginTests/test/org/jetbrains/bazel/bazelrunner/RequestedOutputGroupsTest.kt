package org.jetbrains.bazel.bazelrunner

import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.bazelrunner.requestedOutputGroups
import org.junit.jupiter.api.Test

class RequestedOutputGroupsTest {
  private val noValidations = "--norun_validations"

  @Test
  fun `no output_groups option requests the default output groups and validations`() {
    requestedOutputGroups(emptyList()) shouldBe setOf("default", "_validation")
  }

  @Test
  fun `prefixed values change the default output groups`() {
    requestedOutputGroups(listOf("--output_groups=+a,-default", noValidations)) shouldBe setOf("a")
  }

  @Test
  fun `one value without a prefix drops the default output groups`() {
    requestedOutputGroups(listOf("--output_groups=+a", "--output_groups=b", noValidations)) shouldBe setOf("a", "b")
    requestedOutputGroups(listOf("--output_groups=a,b", "--output_groups=-a", noValidations)) shouldBe setOf("b")
  }

  @Test
  fun `extra default output groups apply only with prefixed values`() {
    requestedOutputGroups(listOf("--extra_default_output_groups=x", "--output_groups=+a", noValidations)) shouldBe
      setOf("default", "x", "a")
    requestedOutputGroups(listOf("--extra_default_output_groups=x", "--output_groups=a", noValidations)) shouldBe setOf("a")
  }

  @Test
  fun `validation output group follows the last validation options`() {
    requestedOutputGroups(listOf("--output_groups=a")) shouldBe setOf("a", "_validation")
    requestedOutputGroups(listOf("--output_groups=a", "--run_validations=false")) shouldBe setOf("a")
    requestedOutputGroups(listOf("--output_groups=a", "--norun_validations", "--run_validations")) shouldBe setOf("a", "_validation")
    requestedOutputGroups(listOf("--output_groups=a", "--experimental_use_validation_aspect")) shouldBe setOf("a", "_validation")
  }

  @Test
  fun `validation removal by output_groups does not remove the validation output group`() {
    requestedOutputGroups(listOf("--output_groups=a,-_validation")) shouldBe setOf("a", "_validation")
  }

  @Test
  fun `disabled validations keep an explicitly requested validation output group`() {
    requestedOutputGroups(listOf("--output_groups=a,+_validation", noValidations)) shouldBe setOf("a", "_validation")
  }

  @Test
  fun `test command requests the default output group`() {
    requestedOutputGroups(listOf("--output_groups=a", noValidations), runTests = true) shouldBe setOf("a", "default")
  }
}
