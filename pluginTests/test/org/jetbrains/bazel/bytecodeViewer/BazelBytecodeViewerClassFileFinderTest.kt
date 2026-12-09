package org.jetbrains.bazel.bytecodeViewer

import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.extensions.ExtensionPointName
import com.intellij.openapi.vfs.JarFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiClassOwner
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.jetbrains.bazel.sync.workspace.languages.jvm.JvmBuildTarget
import org.jetbrains.bazel.sync.workspace.snapshot.OutputLocationCollectionBuilder
import org.jetbrains.bazel.target.targetStorage
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.jetbrains.bazel.test.framework.testBazel
import org.jetbrains.bazel.test.framework.testproject.javaLibrary
import org.jetbrains.bazel.test.framework.testproject.sync
import org.jetbrains.bazel.workspace.model.test.framework.TEST_OUTPUT_ROOT
import org.jetbrains.bsp.protocol.OutputLocation
import org.junit.jupiter.api.Test
import java.lang.reflect.InvocationTargetException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createDirectories

@BazelTestApplication
internal class BazelBytecodeViewerClassFileFinderTest {
  private val fixture by bazelCodeInsightFixture()

  @Test
  fun `finds compiled class file in binary output jar`() {
    val file = fixture.addFileToProject("Sample.java", "public class Sample {}")
    val jarOutput = OutputLocation.Output(TEST_OUTPUT_ROOT, "app/sample.jar")
    val target = javaLibrary("//app:sample") {
      srcs("Sample.java")
      data(JvmBuildTarget(binaryOutputs = OutputLocationCollectionBuilder.ofLocations(listOf(jarOutput))))
    }
    fixture.testBazel.sync { targets(target) }
    val localJar = writeJarOutput(jarOutput, "Sample.class")

    val classFile = runReadActionBlocking {
      val psiClass = (file as PsiClassOwner).classes.single { it.name == "Sample" }
      findClass(psiClass)
    }.shouldNotBeNull()

    classFile.name shouldBe "Sample.class"
    classFile.fileSystem.shouldBeInstanceOf<JarFileSystem>()
    JarFileSystem.getInstance().getVirtualFileForJar(classFile) shouldBe localJar
  }

  @Test
  fun `finds compiled inner class file in binary output jar`() {
    val file = fixture.addFileToProject("Sample.java", "public class Sample { public static class Inner {} }")
    val jarOutput = OutputLocation.Output(TEST_OUTPUT_ROOT, "app/sample.jar")
    val target = javaLibrary("//app:sample") {
      srcs("Sample.java")
      data(JvmBuildTarget(binaryOutputs = OutputLocationCollectionBuilder.ofLocations(listOf(jarOutput))))
    }
    fixture.testBazel.sync { targets(target) }
    val localJar = writeJarOutput(jarOutput, "Sample.class", "Sample\$Inner.class")

    val classFile = runReadActionBlocking {
      val outer = (file as PsiClassOwner).classes.single { it.name == "Sample" }
      val inner = outer.innerClasses.single { it.name == "Inner" }
      findClass(inner)
    }.shouldNotBeNull()

    classFile.name shouldBe "Sample\$Inner.class"
    classFile.fileSystem.shouldBeInstanceOf<JarFileSystem>()
    JarFileSystem.getInstance().getVirtualFileForJar(classFile) shouldBe localJar
  }

  @Test
  fun `returns null when source file has no target`() {
    val file = fixture.addFileToProject("Unmapped.java", "public class Unmapped {}")
    fixture.testBazel.sync()

    val classFile = runReadActionBlocking {
      val psiClass = (file as PsiClassOwner).classes.single { it.name == "Unmapped" }
      findClass(psiClass)
    }

    classFile.shouldBeNull()
  }

  private fun writeJarOutput(location: OutputLocation, vararg entryNames: String): VirtualFile {
    val jarPath = fixture.project.targetStorage.resolveExecrootOutputLocation(location).shouldNotBeNull()
    jarPath.parent.createDirectories()
    ZipOutputStream(Files.newOutputStream(jarPath)).use { zip ->
      for (entryName in entryNames) {
        zip.putNextEntry(ZipEntry(entryName))
        zip.write(byteArrayOf(0xCA.toByte(), 0xFE.toByte(), 0xBA.toByte(), 0xBE.toByte()))
        zip.closeEntry()
      }
    }
    return VirtualFileManager.getInstance().refreshAndFindFileByNioPath(jarPath).shouldNotBeNull()
  }

  private fun findClass(element: PsiClass, containing: PsiClass? = element): VirtualFile? {
    val finder = ExtensionPointName<Any>("ByteCodeViewer.classFileFinder").extensionList
      .single { it.javaClass.name == "org.jetbrains.bazel.bytecodeViewer.BazelBytecodeViewerClassFileFinder" }
    val method = finder.javaClass.getMethod("findClass", PsiClass::class.java, PsiClass::class.java)
    return try {
      method.invoke(finder, element, containing) as VirtualFile?
    }
    catch (e: InvocationTargetException) {
      throw e.targetException
    }
  }
}
