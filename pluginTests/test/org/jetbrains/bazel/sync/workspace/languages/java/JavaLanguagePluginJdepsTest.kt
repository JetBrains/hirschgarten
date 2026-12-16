package org.jetbrains.bazel.sync.workspace.languages.java

import com.google.devtools.build.lib.view.proto.Deps
import com.google.devtools.intellij.aspect.Common.ArtifactLocation
import com.google.devtools.intellij.ideinfo.IntellijIdeInfo.JavaCommonInfo
import com.google.devtools.intellij.ideinfo.IntellijIdeInfo.TargetIdeInfo
import com.google.devtools.intellij.ideinfo.IntellijIdeInfo.TargetKey
import com.intellij.testFramework.common.timeoutRunBlocking
import io.kotest.matchers.collections.shouldContainExactly
import org.jetbrains.bazel.commons.BazelInfo
import org.jetbrains.bazel.commons.BazelRelease
import org.jetbrains.bazel.commons.FullBazelInfo
import org.jetbrains.bazel.commons.orFallbackVersion
import org.jetbrains.bazel.sync.BazelOutFileHardLinks
import org.jetbrains.bazel.sync.workspace.languages.jvm.JvmBuildTarget
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.RecordingBazelOutFileHardLinks
import org.jetbrains.bazel.workspace.model.test.framework.BuildServerMock
import org.jetbrains.bsp.protocol.OutputLocation
import org.jetbrains.bsp.protocol.OutputRoot
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createParentDirectories
import kotlin.io.path.outputStream
import kotlin.io.path.writeText

@BazelTestApplication
class JavaLanguagePluginJdepsTest {
  @TempDir
  lateinit var outputBase: Path

  @Test
  fun `should hard-link the existing jdeps jars and skip the missing ones`(): Unit = timeoutRunBlocking {
    // given a jdeps file that lists an existing jar and a jar that Bazel did not keep
    val execRoot = outputBase.resolve("execroot/_main")
    val binRoot = "bazel-out/k8-fastbuild/bin"
    val existingJar = "$binRoot/dep/libdep.jar"
    val missingJar = "$binRoot/dep/libdep-kt.jar"
    execRoot.resolve(existingJar).createParentDirectories().writeText("")
    execRoot.resolve("$binRoot/app/libapp.jdeps").createParentDirectories().outputStream().use { output ->
      Deps.Dependencies.newBuilder()
        .addDependency(Deps.Dependency.newBuilder().setPath(existingJar).setKind(Deps.Dependency.Kind.EXPLICIT))
        .addDependency(Deps.Dependency.newBuilder().setPath(missingJar).setKind(Deps.Dependency.Kind.EXPLICIT))
        .build()
        .writeTo(output)
    }
    val hardLinks = RecordingBazelOutFileHardLinks()
    val server = object : BuildServerMock() {
      override val bazelInfo: BazelInfo = FullBazelInfo(
        execRoot = execRoot,
        outputBase = outputBase,
        workspaceRoot = outputBase.resolve("workspace"),
        bazelBin = execRoot.resolve(binRoot),
        release = BazelRelease.fromReleaseString("release 8.0.0").orFallbackVersion(),
        false,
        true,
        emptyList(),
      )
      override val outFileHardLinks: BazelOutFileHardLinks = hardLinks
    }
    val target = TargetIdeInfo.newBuilder()
      .setKey(TargetKey.newBuilder().setLabel("@@//app:app"))
      .setJavaCommon(
        JavaCommonInfo.newBuilder()
          .setJvmTarget(true)
          .addJdeps(ArtifactLocation.newBuilder().setRootPath(binRoot).setRelativePath("app/libapp.jdeps").setIsSource(false)),
      )
      .build()

    // when
    val jvmTarget = JavaLanguagePlugin().mapBuildTargetData(server, target).filterIsInstance<JvmBuildTarget>().single()

    // then
    jvmTarget.jdepsJars.map { it.jar } shouldContainExactly listOf(OutputLocation.Output(OutputRoot.of(listOf("k8-fastbuild", "bin")), "dep/libdep.jar"))
    hardLinks.linkedFiles shouldContainExactly listOf(execRoot.resolve(existingJar))
  }
}
