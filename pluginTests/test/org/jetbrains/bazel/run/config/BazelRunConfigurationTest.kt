package org.jetbrains.bazel.run.config

import com.intellij.openapi.util.JDOMUtil
import org.jdom.Element
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.run.RunHandlerProvider
import org.jetbrains.bazel.run.state.GenericRunState
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@BazelTestApplication
class BazelRunConfigurationTest {
  private val myFixture by bazelCodeInsightFixture()

  @ParameterizedTest
  @ValueSource(strings = ["//app:bin", "  //some package:first   @repo//other package:second   //some package:first  "])
  fun `restore target text after loading a configuration`(text: String) {
    val configuration = createConfiguration()
    configuration.updateTargets(text, runHandlerProvider())
    val element = Element("configuration")
    configuration.writeExternal(element)

    val restored = createConfiguration()
    restored.readExternal(element)

    assertEquals(configuration.targets, restored.targets)
    assertEquals(configuration.targets.joinToString(" ") { it.toString() }, restored.targetListString)
    restored.updateTargets(restored.targetListString)
    assertEquals(configuration.targets, restored.targets)
  }

  @Test
  fun `update target text when setting a run provider`() {
    val configuration = createConfiguration()
    val targets = listOf(Label.parse("//app:bin"))

    configuration.updateRunProvider(targets, runHandlerProvider())

    assertEquals(targets, configuration.targets)
    assertEquals("@//app:bin", configuration.targetListString)
  }

  @ParameterizedTest
  @ValueSource(strings = ["//app:bin /", "//app:bin @repo", "//...:bin"])
  fun `invalid target text leaves the configuration unchanged`(text: String) {
    val configuration = createConfiguration()
    val originalText = "  //app:original  "
    configuration.updateTargets(originalText, runHandlerProvider())
    val targets = configuration.targets
    val handler = configuration.handler

    repeat(2) {
      assertFailsWith<IllegalArgumentException> { configuration.updateTargets(text) }
      assertEquals(originalText, configuration.targetListString)
      assertEquals(targets, configuration.targets)
      assertSame(handler, configuration.handler)
    }
  }

  @Test
  fun `a file of the former hand-written format loads`() {
    val element = JDOMUtil.load("""
      <configuration name="old" type="BazelRunConfigurationType">
        <bsp-state handler-provider-id="GenericRunHandlerProvider" forced-handler-provider-id="GenericRunHandlerProvider" check-visibility="false">
          <bsp-target>@//app:bin</bsp-target>
          <bsp-target>@//app:lib</bsp-target>
          <handler-state programArguments="--foo" />
        </bsp-state>
      </configuration>
      """.trimIndent())

    val configuration = createConfiguration()
    configuration.readExternal(element)

    assertEquals(listOf(Label.parse("//app:bin"), Label.parse("//app:lib")), configuration.targets)
    assertEquals("GenericRunHandlerProvider", configuration.forcedHandlerProviderId)
    assertEquals(false, configuration.doVisibilityCheck)
    assertEquals("--foo", (configuration.handler!!.state as GenericRunState).programArguments)
  }

  @Test
  fun `a save keeps the XML shape of the former format`() {
    val configuration = createConfiguration()
    configuration.updateTargets("//app:bin //app:lib", runHandlerProvider())
    (configuration.handler!!.state as GenericRunState).programArguments = "--foo"

    val element = Element("configuration")
    configuration.writeExternal(element)

    val bspState = element.getChild("bsp-state")!!
    assertEquals(listOf("@//app:bin", "@//app:lib"), bspState.getChildren("bsp-target").map { it.text })
    assertEquals("GenericRunHandlerProvider", bspState.getAttributeValue("handler-provider-id"))
    // the former reader falls back to true when the attribute is missing
    assertNull(bspState.getAttributeValue("check-visibility"))
    assertEquals("--foo", bspState.getChild("handler-state")!!.getAttributeValue("programArguments"))
  }

  @Test
  fun `each persisted change bumps the options modification count`() {
    val configuration = createConfiguration()
    var count = configuration.options.modificationCount

    fun assertBumped() {
      assertTrue(configuration.options.modificationCount > count)
      count = configuration.options.modificationCount
    }

    configuration.updateTargets("//app:bin", runHandlerProvider())
    assertBumped()
    (configuration.handler!!.state as GenericRunState).programArguments = "--foo"
    assertBumped()
    configuration.updateForcedHandlerProvider("GenericRunHandlerProvider")
    assertBumped()
    configuration.disableVisibilityCheck()
    assertBumped()
  }

  @Test
  fun `a clone changes independently of the original`() {
    val configuration = createConfiguration()
    configuration.updateTargets("//app:bin", runHandlerProvider())
    (configuration.handler!!.state as GenericRunState).programArguments = "--foo"

    val clone = configuration.clone() as BazelRunConfiguration
    val countBefore = configuration.options.modificationCount

    clone.updateTargets("//app:lib")
    clone.disableVisibilityCheck()
    (clone.handler!!.state as GenericRunState).programArguments = "--bar"

    assertEquals(listOf(Label.parse("//app:bin")), configuration.targets)
    assertEquals(true, configuration.doVisibilityCheck)
    assertEquals("--foo", (configuration.handler!!.state as GenericRunState).programArguments)
    assertEquals(countBefore, configuration.options.modificationCount)
    assertEquals(listOf(Label.parse("//app:lib")), clone.targets)
    assertEquals("--bar", (clone.handler!!.state as GenericRunState).programArguments)
  }

  private fun createConfiguration(): BazelRunConfiguration =
    BazelRunConfigurationType().createTemplateConfiguration(myFixture.project) as BazelRunConfiguration

  private fun runHandlerProvider(): RunHandlerProvider =
    requireNotNull(RunHandlerProvider.findRunHandlerProvider("GenericRunHandlerProvider"))
}
