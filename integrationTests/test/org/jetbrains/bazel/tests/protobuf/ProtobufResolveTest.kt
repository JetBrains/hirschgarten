package org.jetbrains.bazel.tests.protobuf

import com.intellij.driver.sdk.step
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import com.intellij.openapi.ui.playback.commands.AbstractCommand.CMD_PREFIX
import com.intellij.tools.ide.performanceTesting.commands.CommandChain
import com.intellij.tools.ide.performanceTesting.commands.assertCurrentFile
import com.intellij.tools.ide.performanceTesting.commands.checkOnRedCode
import com.intellij.tools.ide.performanceTesting.commands.goToDeclaration
import com.intellij.tools.ide.performanceTesting.commands.goToImplementation
import com.intellij.tools.ide.performanceTesting.commands.goto
import com.intellij.tools.ide.performanceTesting.commands.openFile
import org.jetbrains.bazel.data.IdeaBazelCases
import org.jetbrains.bazel.data.BazelProjectConfigurer
import org.jetbrains.bazel.data.simpleBazelProject
import org.jetbrains.bazel.base.IdeStarterBaseProjectTest
import org.jetbrains.bazel.base.buildAndSync
import org.jetbrains.bazel.base.execute
import org.jetbrains.bazel.base.syncBazelProject
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.minutes

private val PROTOBUF_RESOLVE_PROJECT = simpleBazelProject(
  path = "protobufTest",
  configureProject = { context ->
    BazelProjectConfigurer.configureProjectBeforeUseWithoutBazelClean(context)
  },
)

/**
 * ```sh
 * bazel test //plugins/bazel/integrationTests:integrationTests_test --test_env=JB_TEST_FILTER=org.jetbrains.bazel.tests.protobuf.ProtobufResolveTest --test_output=errors --nocache_test_results
 * ```
 */
class ProtobufResolveTest : IdeStarterBaseProjectTest() {
  override val timeout = 30.minutes

  @Test
  fun `protobuf imports should resolve without red code`() {
    createContext("protobufResolve", IdeaBazelCases.withProject(PROTOBUF_RESOLVE_PROJECT))
      .runIdeWithDriver(runTimeout = timeout)
      .useDriverAndCloseIde {
        ideFrame {
          syncBazelProject()
          execute { buildAndSync() }
          waitForIndicators(10.minutes)

          step("Check pure") {
            execute { openFile("pure/libA/lib_a.proto") }
            takeScreenshot("afterPureLibAProtoOpenFile")
            execute { checkOnRedCode() }

            execute { openFile("pure/libB/lib_b.proto") }
            takeScreenshot("afterPureLibBProtoOpenFile")
            execute { checkOnRedCode() }
            execute { goto(10,14)}
            takeScreenshot("beforePureNavigation")
            execute { goToDeclaration() }
            takeScreenshot("afterPureNavigation")
            execute { assertCurrentFileDirectory("pure/libA/lib_a.proto")}

            execute { openFile("pure/consumerJava/Main.java") }
            takeScreenshot("afterPureLibAConsumerJavaOpenFile")
            execute { checkOnRedCode() }
          }

          step("Check prefix") {
            execute { openFile("prefix/libA/lib_a.proto") }
            takeScreenshot("afterPrefixLibAProtoOpenFile")
            execute { checkOnRedCode() }

            execute { openFile("prefix/libB/lib_b.proto") }
            takeScreenshot("afterPrefixLibBProtoOpenFile")
            execute { checkOnRedCode() }
            execute { goto(10,14)}
            takeScreenshot("beforePrefixNavigation")
            execute { goToDeclaration() }
            takeScreenshot("afterPrefixNavigation")
            execute { assertCurrentFileDirectory("prefix/libA/lib_a.proto")}

            execute { openFile("prefix/consumerJava/Main.java") }
            takeScreenshot("afterPrefixLibAConsumerJavaOpenFile")
            execute { checkOnRedCode() }
          }

          step("Check stripped1") {
            execute { openFile("stripped1/libA/src/package/lib_a.proto") }
            takeScreenshot("afterStripped1LibAProtoOpenFile")
            execute { checkOnRedCode() }

            execute { openFile("stripped1/libB/lib_b.proto") }
            takeScreenshot("afterStripped1LibBProtoOpenFile")
            execute { checkOnRedCode() }
            execute { goto(10,14)}
            takeScreenshot("beforeStripped1Navigation")
            execute { goToDeclaration() }
            takeScreenshot("afterStripped2Navigation")
            execute { assertCurrentFileDirectory("stripped1/libA/src/package/lib_a.proto")}

            execute { openFile("stripped1/consumerJava/Main.java") }
            takeScreenshot("afterStripped1LibAConsumerJavaOpenFile")
            execute { checkOnRedCode() }
          }

          step("Check stripped2") {
            execute { openFile("stripped2/libA/src/package/lib_a.proto") }
            takeScreenshot("afterStripped2LibAProtoOpenFile")
            execute { checkOnRedCode() }

            execute { openFile("stripped2/libB/lib_b.proto") }
            takeScreenshot("afterStripped2LibBProtoOpenFile")
            execute { checkOnRedCode() }
            execute { goto(10,14)}
            takeScreenshot("beforeStripped2Navigation")
            execute { goToDeclaration() }
            takeScreenshot("afterStripped2Navigation")
            execute { assertCurrentFileDirectory("stripped2/libA/src/package/lib_a.proto")}

            execute { openFile("stripped2/consumerJava/Main.java") }
            takeScreenshot("afterStripped2LibAConsumerJavaOpenFile")
            execute { checkOnRedCode() }
          }

          step("Check navigation into generated code") {
            execute { openFile("stripped2/consumerJava/Main.java") }
            execute { goto(6, 16) }
            takeScreenshot("beforeGotoImplementation")
            execute { goToImplementation() }
            takeScreenshot("afterGotoImplementation")
            execute { assertCurrentFile("LibB.java") }
            execute { checkOnRedCode() }
          }
        }
      }
  }

  private fun <T : CommandChain> T.assertCurrentFileDirectory(qualifiedName: String): T {
    addCommand("${CMD_PREFIX}assertCurrentFileDirectory $qualifiedName")
    return this
  }

}
