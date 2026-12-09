package org.jetbrains.bazel.redcodes

import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.testFramework.common.timeoutRunBlocking
import com.intellij.workspaceModel.core.fileIndex.WorkspaceFileIndex
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelSyncCodeInsightFixture
import org.jetbrains.bazel.test.framework.checkHighlighting
import org.jetbrains.bazel.test.framework.enableGoHighlighting
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.minutes

@BazelTestApplication
class GoSourceEmbedTest {

  private val fixture by bazelSyncCodeInsightFixture(
    "redcodes/go_source_embed",
    buildProject = true,
    configure = { it.enableGoHighlighting() },
  )

  @Test
  fun `resolves generated function from embedded go_source target`(): Unit = timeoutRunBlocking(
    timeout = 5.minutes,
    context = Dispatchers.Default,
  ) {
    fixture.checkHighlighting("testa/testa.go")
    val (sourceFile, generatedFile) = withContext(Dispatchers.EDT) {
      val file = fixture.file
      val sourceReference = file.findReferenceAt(file.text.indexOf("FromSourceFile"))
        .shouldNotBeNull()
      val generatedReference = file.findReferenceAt(file.text.indexOf("FromGeneratedFile"))
        .shouldNotBeNull()
      val resolvedSource = sourceReference.resolve()?.containingFile?.virtualFile.shouldNotBeNull()
      val resolvedGenerated = generatedReference.resolve()?.containingFile?.virtualFile.shouldNotBeNull()
      resolvedSource to resolvedGenerated
    }
    sourceFile.name shouldBe "src.go"
    generatedFile.name shouldBe "gen.go"
    readAction { WorkspaceFileIndex.getInstance(fixture.project).isIndexable(generatedFile) }
      .shouldBeTrue()
  }
}
