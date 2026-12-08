package org.jetbrains.bazel.redcodes

import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.openapi.application.smartReadAction
import com.intellij.psi.PsiManager
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelSyncCodeInsightFixture
import org.jetbrains.bazel.test.framework.checkHighlighting
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS

@BazelTestApplication
@EnabledOnOs(OS.LINUX)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OldProtobufTest {
  private val fixture by bazelSyncCodeInsightFixture("redcodes/old_protobuf", buildProject = true)

  @Test
  fun testProtoHighlighting() = runBlocking(Dispatchers.Default) {
    withContext(Dispatchers.EDT) {
      fixture.checkHighlighting("consumerJava/Main.java")
      fixture.checkHighlighting("libA/lib_a.proto")
      fixture.checkHighlighting("libB/lib_b.proto")
    }
  }

  @Test
  fun testHighlightingOfGeneratedFiles() {
    runBlocking(Dispatchers.Default) {

      val generatedCodeFile = smartReadAction(fixture.project) {
        val mainFile = PsiManager.getInstance(fixture.project)
          .findFile(fixture.findFileInTempDir("consumerJava/Main.java"))
          .shouldNotBeNull()
        val reference = mainFile.findReferenceAt(mainFile.text.indexOf("OtherMessage"))
          .shouldNotBeNull()
        reference.resolve()?.navigationElement?.containingFile?.virtualFile
      }.shouldNotBeNull()
      generatedCodeFile.extension shouldBe "java"
      withContext(Dispatchers.EDT) {
        fixture.configureFromExistingVirtualFile(generatedCodeFile)
        fixture.checkHighlighting()
      }
    }
  }
}
