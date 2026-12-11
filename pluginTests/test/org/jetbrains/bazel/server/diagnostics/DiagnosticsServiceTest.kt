package org.jetbrains.bazel.server.diagnostics

import com.intellij.build.BuildProgressListener
import com.intellij.build.events.FileMessageEvent
import com.intellij.build.events.MessageEvent
import com.intellij.build.output.BuildOutputMulticaster.Companion.asMulticaster
import com.intellij.build.output.BuildOutputText
import io.kotest.matchers.collections.shouldContainExactly
import kotlinx.coroutines.runBlocking
import org.jetbrains.bazel.server.bep.AnsiEscapeCodes
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.ui.console.BazelOutputParserProvider
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.Path
import kotlin.io.path.invariantSeparatorsPathString

private const val ESC = "\u001B"

@BazelTestApplication
class DiagnosticsServiceTest {
  @Test
  fun `Bazel error in a BUILD file`() {
    parse(
      """
      Loading:
      Loading: 0 packages loaded
      Analyzing: target //path/to/package:test (0 packages loaded, 0 targets configured)
      INFO: Analyzed target //path/to/package:test (0 packages loaded, 0 targets configured).
      INFO: Found 1 target...
      [0 / 3] [Prepa] BazelWorkspaceStatusAction stable-status.txt
      ERROR: /user/workspace/path/to/package/BUILD:12:37: in java_test rule //path/to/package:test: target '//path/to/another/package:lib' is not visible from target '//path/to/package:test'. Check the visibility declaration of the former target if you think the dependency is legitimate
      """.trimIndent()
    ) shouldContainExactly listOf(
      "ERROR /user/workspace/path/to/package/BUILD:12:37 in java_test rule //path/to/package:test: target '//path/to/another/package:lib' is not visible from target '//path/to/package:test'. Check the visibility declaration of the former target if you think the dependency is legitimate [line 7]",
    )
  }

  @Test
  fun `Bazel error with timestamps ends before the next Bazel message`() {
    parse(
      """
      (13:01:31) INFO: Invocation ID: 636008be-6d0e-42d7-b710-6a5f7ab8c5c2
      (13:01:31) ERROR: /home/user/example/src/BUILD.bazel:3:12: in java_binary rule //src:use: Visibility error:
      target '//src/lib:data' is not visible from
      target '//src:use'
      Recommendation: modify the visibility declaration if you think the dependency is legitimate. For more info see https://bazel.build/concepts/visibility
      (13:01:31) INFO: Elapsed time: 0.3s
      """.trimIndent()
    ) shouldContainExactly listOf(
      "ERROR /home/user/example/src/BUILD.bazel:3:12 in java_binary rule //src:use: Visibility error: [lines 2-5]",
    )
  }

  @Test
  fun `Bazel errors with color codes and without a location`() {
    parse(
      """
      $ESC[31m${ESC}[1mERROR: $ESC[0mmodule extension @@googleapis+//:extensions.bzl%switched_rules does not generate repository "com_google_googleapis_imports"
      $ESC[31m${ESC}[1mERROR: $ESC[0mResults may be incomplete as 1 extension failed.
      """.trimIndent()
    ) shouldContainExactly listOf(
      "ERROR - module extension @@googleapis+//:extensions.bzl%switched_rules does not generate repository \"com_google_googleapis_imports\" [line 1]",
      "ERROR - Results may be incomplete as 1 extension failed. [line 2]",
    )
  }

  @Test
  fun `Bazel warning`() {
    parse("WARNING: /user/workspace/src/BUILD:1:1: target '//src:old' is deprecated") shouldContainExactly listOf(
      "WARNING /user/workspace/src/BUILD:1:1 target '//src:old' is deprecated [line 1]",
    )
  }

  @Test
  fun `Starlark traceback gives the location of the last frame and the error line`() {
    parse(
      """
      ERROR: Traceback (most recent call last):
      	File "/user/workspace/src/BUILD", line 3, column 6, in <toplevel>
      		foo()
      Error: name 'foo' is not defined
      ERROR: error loading package 'src': compilation of module 'src/BUILD' failed
      """.trimIndent()
    ) shouldContainExactly listOf(
      "ERROR /user/workspace/src/BUILD:3:6 Error: name 'foo' is not defined [lines 1-4]",
      "ERROR - error loading package 'src': compilation of module 'src/BUILD' failed [line 5]",
    )
  }

  @Test
  fun `compiler messages inside a Bazel error are parsed too`() {
    parse(
      """
      ERROR: /user/workspace/src/BUILD:3:13: Compiling Java headers src/libfoo-hjar.jar (1 source file) failed: (Exit 1): java failed
      src/Foo.java:3: error: cannot find symbol
        Bar b;
        ^
      Target //src:foo failed to build
      INFO: Elapsed time: 0.3s
      """.trimIndent()
    ) shouldContainExactly listOf(
      "ERROR /user/workspace/src/BUILD:3:13 Compiling Java headers src/libfoo-hjar.jar (1 source file) failed: (Exit 1): java failed [lines 1-5]",
      "ERROR /user/workspace/src/Foo.java:3:3 cannot find symbol [lines 2-4]",
    )
  }

  @Test
  fun `scalac errors in 2 source files`() {
    parse(
      """
      |path/to/package/Test1.scala:21: error: type mismatch;
      |  found   : Int(42)
      |  required: String
      |    val x: String = 42
      |                    ^
      |path/to/package/Test2.scala:37: error: type mismatch;
      |  found   : String("test")
      |  required: Int
      |    val x: Int = "test"
      |                 ^
      |2 errors
      |Build failed
      |java.lang.RuntimeException: Build failed
      |  at io.bazel.rulesscala.scalac.ScalacWorker.compileScalaSources(ScalacWorker.java:280)
      """.trimMargin()
    ) shouldContainExactly listOf(
      "ERROR /user/workspace/path/to/package/Test1.scala:21:21 type mismatch; [lines 1-5]",
      "ERROR /user/workspace/path/to/package/Test2.scala:37:18 type mismatch; [lines 6-10]",
    )
  }

  @Test
  fun `scalac errors and warnings`() {
    parse(
      """
      |project/src/main/scala/com/example/project/File1.scala:11: error: type mismatch;
      |  found   : String("sd")
      |  required: Int
      |    val x: Int = "sd"
      |                 ^
      |project/src/main/scala/com/example/project/File1.scala:11: warning: local val x in method promote is never used
      |  val x: Int = "sd"
      |      ^
      |project/src/main/scala/com/example/project/File2.scala:28: warning: private val File2ProtocolWriter in object File2 is never used
      |private implicit val File2ProtocolWriter: ConfigWriter[File2Protocol] =
      |                     ^
      |three warnings found
      |one error found
      """.trimMargin()
    ) shouldContainExactly listOf(
      "ERROR /user/workspace/project/src/main/scala/com/example/project/File1.scala:11:18 type mismatch; [lines 1-5]",
      "WARNING /user/workspace/project/src/main/scala/com/example/project/File1.scala:11:7 local val x in method promote is never used [lines 6-8]",
      "WARNING /user/workspace/project/src/main/scala/com/example/project/File2.scala:28:22 private val File2ProtocolWriter in object File2 is never used [lines 9-11]",
    )
  }

  @Test
  fun `scalac warning with an unindented detail line`() {
    parse(
      """
      |intellij/release-tool/src/main/scala/com/intellij/releasetool/PluginResolver.scala:14: warning: match may not be exhaustive.
      |It would fail on the following inputs: Bundled(_), Direct(_)
      |    key match {
      |    ^
      |four warnings found
      |INFO: Elapsed time: 35,391s, Critical Path: 17,41s
      """.trimMargin()
    ) shouldContainExactly listOf(
      "WARNING /user/workspace/intellij/release-tool/src/main/scala/com/intellij/releasetool/PluginResolver.scala:14:5 match may not be exhaustive. [lines 1-4]",
    )
  }

  @Test
  fun `kotlinc errors, printed twice by the worker`() {
    parse(
      """
      src/Test.kt:12:18: error: type mismatch: inferred type is String but Int was expected
      val int: Int = "STRING"
      ^
      src/Test.kt:13:24: error: the integer literal does not conform to the expected type String
      val string: String = 1
      ^
      kwi 13, 2022 12:07:04 PM worker request 0
      SEVERE: Compilation failure: compile phase failed:
      src/Test.kt:12:18: error: type mismatch: inferred type is String but Int was expected
      val int: Int = "STRING"
      ^
      """.trimIndent()
    ) shouldContainExactly listOf(
      "ERROR /user/workspace/src/Test.kt:12:18 type mismatch: inferred type is String but Int was expected [lines 1-3]",
      "ERROR /user/workspace/src/Test.kt:13:24 the integer literal does not conform to the expected type String [lines 4-6]",
      "ERROR /user/workspace/src/Test.kt:12:18 type mismatch: inferred type is String but Int was expected [lines 9-11]",
    )
  }

  @Test
  fun `kotlinc error with a long candidate list`() {
    parse(
      """
      src/Parser.kt:10:1: error: example error.
      src/Parser.kt:57:12: error: none of the following candidates is applicable:
      fun <T> Pair<T, T>.toList(): List<T>
      fun <K, V> Map<out K, V>.toList(): List<Pair<K, V>>
      fun CharSequence.toList(): List<Char>
                .toList()
                 ^^^^^^
      INFO: Build succeeded for only 179 of 366 top-level targets
      """.trimIndent()
    ) shouldContainExactly listOf(
      "ERROR /user/workspace/src/Parser.kt:10:1 example error. [line 1]",
      "ERROR /user/workspace/src/Parser.kt:57:12 none of the following candidates is applicable: [lines 2-7]",
    )
  }

  @Test
  fun `javac errors`() {
    parse(
      """
      server/src/main/java/org/jetbrains/bazel/server/sync/ProjectResolver.java:20: error: symbol not found org.jetbrains.bazel.server.bsp.config.ProjectViewProvider
      import org.jetbrains.bazel.server.bsp.config.ProjectViewProvider;
             ^
      server/src/main/java/org/jetbrains/bazel/server/bep/BepServer.java:55: error: cannot find symbol
          return new BepStreamObserver(thi, responseObserver);
                                       ^
        symbol:   variable thi
        location: class BepServer
      """.trimIndent()
    ) shouldContainExactly listOf(
      "ERROR /user/workspace/server/src/main/java/org/jetbrains/bazel/server/sync/ProjectResolver.java:20:8 symbol not found org.jetbrains.bazel.server.bsp.config.ProjectViewProvider [lines 1-3]",
      "ERROR /user/workspace/server/src/main/java/org/jetbrains/bazel/server/bep/BepServer.java:55:34 cannot find symbol [lines 4-8]",
    )
  }

  @Test
  fun `clang error with color codes`() {
    parse("$ESC[1mmain/echo.cc:12:44: $ESC[0m$ESC[0;1;31merror: $ESC[0m$ESC[1muse of undeclared identifier 'x'$ESC[0m") shouldContainExactly listOf(
      "ERROR /user/workspace/main/echo.cc:12:44 use of undeclared identifier 'x' [line 1]",
    )
  }

  @Test
  fun `gcc warning with a note`() {
    parse(
      """
      src/main.cc:10:5: warning: 'x' may be used uninitialized [-Wmaybe-uninitialized]
         10 |   foo(x);
            |   ^~~~~~
      src/main.cc:5:9: note: 'x' declared here
          5 |   int x;
            |       ^
      """.trimIndent()
    ) shouldContainExactly listOf(
      "WARNING /user/workspace/src/main.cc:10:5 'x' may be used uninitialized [-Wmaybe-uninitialized] [lines 1-3]",
    )
  }

  @Test
  fun `Scala 3 errors with color codes`() {
    parse(
      """
      |$ESC[31m$ESC[31m-- [E007] Type Mismatch Error: Hello.scala:18:20 -------------------------------$ESC[0m$ESC[0m
      |$ESC[31m18 |$ESC[0m  def hello3: Int = "Hello"
      |$ESC[31m$ESC[31m   |$ESC[0m                    ^^^^^^^$ESC[0m
      |$ESC[31m   |$ESC[0m                    Found:    ("Hello" : String)
      |$ESC[31m   |$ESC[0m                    Required: Int
      |$ESC[31m   |$ESC[0m
      |$ESC[31m   |$ESC[0m longer explanation available when compiling with `-explain`
      |-- [E006] Not Found Error: drd/messaging/src/main/scala/bots/Bot.scala:143:26
      |143 |        val messageJson = makeMessage(sendPkt.data)
      ||                         ^^^^^^^^^^^
      ||                          Not found: makeMessage
      |2 errors found
      """.trimMargin()
    ) shouldContainExactly listOf(
      "ERROR /user/workspace/Hello.scala:18:20 Found:    (\"Hello\" : String) [lines 1-7]",
      "ERROR /user/workspace/drd/messaging/src/main/scala/bots/Bot.scala:143:26 Not found: makeMessage [lines 8-11]",
    )
  }

  @Test
  fun `Scala 3 diagnostics without an explanation id`() {
    parse(
      """
      |-- Error: path/to/file.scala:27:10
      |27 |  verride type Env = MyEnv
      |   |          ^^^^
      |   |          end of statement expected but 'type' found
      |-- Warning: path/to/file.scala:13:24
      |13 |import scala.concurrent.ExecutionContext
      |   |                        ^^^^^^^^^^^^^^^^
      |   |                        unused import
      """.trimMargin()
    ) shouldContainExactly listOf(
      "ERROR /user/workspace/path/to/file.scala:27:10 end of statement expected but 'type' found [lines 1-4]",
      "WARNING /user/workspace/path/to/file.scala:13:24 unused import [lines 5-8]",
    )
  }

  @Test
  fun `IntelliJ JVM rules runner errors`() {
    val specialCharsPathSegment = "path with #!@$%^&(){}[]+=-_"
    parse(
      """
      Javac Runner: Error: cannot find symbol
        symbol:   variable bar
        location: class Bar
        /Users/user/$specialCharsPathSegment/src/Foo.java:106:26
        code: "bar"
      Kotlinc Runner: Error: Unresolved reference 'foo'.
        /Users/user/project/src/Foo.kt:25:90
      Kotlinc Runner: Error: None of the following candidates is applicable:
      fun <T> Array<out T>.toList(): List<T>
      fun ByteArray.toList(): List<Byte>
      	/Users/user/project/src/package/Zoo.kt:31:3
      """.trimIndent()
    ) shouldContainExactly listOf(
      "ERROR /Users/user/$specialCharsPathSegment/src/Foo.java:106:26 cannot find symbol [lines 1-4]",
      "ERROR /Users/user/project/src/Foo.kt:25:90 Unresolved reference 'foo'. [lines 6-7]",
      "ERROR /Users/user/project/src/package/Zoo.kt:31:3 None of the following candidates is applicable: [lines 8-11]",
    )
  }

  @Test
  @EnabledOnOs(OS.WINDOWS)
  fun `Bazel error with a Windows drive letter in the path`() {
    parse("ERROR: Z:/buildagent/work/project/BUILD:6:13: in something_something rule ... visibility ...") shouldContainExactly listOf(
      "ERROR Z:/buildagent/work/project/BUILD:6:13 in something_something rule ... visibility ... [line 1]",
    )
  }

  private fun parse(output: String): List<String> {
    val events = CopyOnWriteArrayList<MessageEvent>()
    val listener = BuildProgressListener { _, event -> events.add(event as MessageEvent) }
    val parser = BazelOutputParserProvider.createOutputParser(Path("/user/workspace"), "task", listener.asMulticaster("build"))
    runBlocking {
      for ((index, line) in output.lines().withIndex()) {
        parser.notifyTextAvailable(BuildOutputText.createOutputText(index + 1, AnsiEscapeCodes.strip(line) + "\n"))
      }
      parser.close()
    }
    return events.map { it.render() }
  }

  private fun MessageEvent.render(): String {
    val position = (this as? FileMessageEvent)?.filePosition
      ?.let { "${it.path!!.invariantSeparatorsPathString}:${it.startLine + 1}:${it.startColumn + 1}" }
      ?: "-"
    val lines = outputIds.map { it as Int }
    val range = if (lines.size == 1) "line ${lines.single()}" else "lines ${lines.first()}-${lines.last()}"
    return "$kind $position $message [$range]"
  }
}
