package org.jetbrains.bazel.clion

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.editor.Document
import com.intellij.openapi.util.Disposer
import com.intellij.psi.PsiFile
import com.intellij.testFramework.common.timeoutRunBlocking
import com.intellij.testFramework.junit5.SystemPropertyClassLevel
import com.intellij.testFramework.junit5.TestDisposable
import com.intellij.testFramework.replaceService
import com.jetbrains.cidr.lang.CLanguageKind
import com.jetbrains.cidr.lang.preprocessor.OCUnresolvedIncludes
import com.jetbrains.cidr.lang.workspace.OCWorkspace
import com.jetbrains.cidr.lang.workspace.compiler.ClangCompilerKind
import com.jetbrains.cidr.lang.workspace.compiler.GCCCompilerKind
import com.jetbrains.cidr.lang.workspace.compiler.MSVCCompilerKind
import com.jetbrains.cidr.lang.workspace.compiler.OCCompilerKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.bazel.clion.ui.notifications.CcUnresolvedImportChecker
import org.jetbrains.bazel.clion.workspace.CC_CLIENT_KEY
import org.jetbrains.bazel.clion.workspace.CcResolveConfiguration
import org.jetbrains.bazel.clion.workspace.CcTargetUtils
import org.jetbrains.bazel.clion.workspace.encode
import org.jetbrains.bazel.clion.workspace.entities.CcToolchainCompilerInfoEntity
import org.jetbrains.bazel.fixtures.CcProjectBuilder
import org.jetbrains.bazel.fixtures.CcTargetBuilder
import org.jetbrains.bazel.fixtures.CcTestApplication
import org.jetbrains.bazel.label.DependencyLabelKind
import org.jetbrains.bazel.sync.workspace.snapshot.OutputLocationCollectionBuilder
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceConfigurationId
import org.jetbrains.bazel.sync.workspace.snapshot.workspaceSnapshotOrNull
import org.jetbrains.bazel.target.targetStorage
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.jetbrains.bazel.test.framework.testBazel
import org.jetbrains.bazel.test.framework.testproject.sync
import org.jetbrains.bazel.test.framework.testproject.updateWorkspaceModel
import org.jetbrains.bazel.test.framework.testproject.writeFile
import org.jetbrains.bazel.workspace.model.test.framework.TEST_OUTPUT_ROOT
import org.jetbrains.bazel.workspacemodel.entities.BazelProjectEntitySource
import org.jetbrains.bazel.workspacemodel.entities.WorkspaceModelTargetKey
import org.jetbrains.bsp.protocol.BuildTarget
import org.jetbrains.bsp.protocol.OutputLocation
import org.jetbrains.bsp.protocol.copy
import org.jetbrains.bsp.protocol.toExecrootPath
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

@CcTestApplication
@SystemPropertyClassLevel("patch.engine.backend.freeze.timeout", "-1")
class CcUnresolvedImportCheckerTest {
  private val fixture by bazelCodeInsightFixture()
  private val checker = CcUnresolvedImportChecker()
  private val unresolvedIncludes = MutableStateFlow<Set<String>?>(null)
  private val mainTarget = ccLibrary("//app:main") {
    srcs("Main.cpp")
    deps(ccLibrary("//lib:dependency"))
  }

  @BeforeEach
  fun setUp(@TestDisposable disposable: Disposable) {
    val service = object : OCUnresolvedIncludes {
      override fun unresolvedIncludes(document: Document): StateFlow<Set<String>?> = unresolvedIncludes
    }
    ApplicationManager.getApplication().replaceService(OCUnresolvedIncludes::class.java, service, disposable)
  }

  @Test
  fun `does not suggest generation without generated dependencies`() {
    val file = prepare(ccLibrary("//lib:dependency") { srcs("Dependency.cpp") })

    assertThat(check(file)).isFalse()
  }

  @Test
  fun `does not suggest generation for an unrelated generated target`() {
    val file = prepare(ccLibrary("//lib:dependency"), ccLibrary("//other:generated") { srcs("Other.cpp", generated = true) })

    assertThat(check(file)).isFalse()
  }

  @ParameterizedTest
  @ValueSource(booleans = [false, true])
  fun `suggests generation only while a generated source is missing`(generated: Boolean) {
    val file = prepare(generatedDependency())
    if (generated) writeOutput("Generated.cpp")

    assertThat(check(file)).isEqualTo(!generated)
  }

  @ParameterizedTest
  @ValueSource(strings = ["headers", "textualHeaders", "compilationHeaders"])
  fun `checks generated headers in C++ target data`(field: String) {
    val dependency = ccLibrary("//lib:dependency") {
      when (field) {
        "headers" -> hdrs("Generated.inc", generated = true)
        "textualHeaders" -> textualHdrs("Generated.inc", generated = true)
        "compilationHeaders" -> {
          hdrs("Generated.inc", generated = true)
          noRuleContext()
        }
      }
    }
    val file = prepare(dependency)

    assertThat(check(file)).isTrue()
    writeOutput("Generated.inc")
    assertThat(check(file)).isFalse()
  }

  @Test
  fun `ignores transitive dependencies`() {
    val generated = generatedDependency("//lib:generated")
    val file = prepare(ccLibrary("//lib:dependency") { deps(generated) }, generated)

    assertThat(check(file)).isFalse()
  }

  @ParameterizedTest
  @ValueSource(booleans = [false, true])
  fun `suggests generation only while a generated source of the same target is missing`(generated: Boolean) {
    val file = addMainFile()
    val main = ccLibrary("//app:main") {
      srcs("Main.cpp")
      srcs("Generated.cpp", generated = true)
    }
    fixture.testBazel.sync { targets(main) }
    unresolvedIncludes.value = setOf("missing.h")
    if (generated) writeOutput("Generated.cpp")

    assertThat(check(file)).isEqualTo(!generated)
  }

  @ParameterizedTest
  @ValueSource(strings = ["generated.txt", "libgenerated.a", "libgenerated.so"])
  fun `ignores outputs that are not C++ code`(path: String) {
    val file = prepare(ccLibrary("//lib:dependency") { srcs(path, generated = true) })

    assertThat(check(file)).isFalse()
  }

  @Test
  fun `ignores generated resources`() {
    val dependency = ccLibrary("//lib:dependency").copy(
      resources = OutputLocationCollectionBuilder.ofLocations(listOf(OutputLocation.Output(TEST_OUTPUT_ROOT, "Generated.h"))),
    )
    val file = prepare(dependency)

    assertThat(check(file)).isFalse()
  }

  @Test
  fun `requires an unresolved include`() {
    val file = prepare(generatedDependency(), unresolved = emptySet())

    assertThat(check(file)).isFalse()
  }

  @Test
  fun `does not suggest generation while the engine does not track the document`() {
    val file = prepare(generatedDependency(), unresolved = null)

    assertThat(check(file)).isFalse()
  }

  @Test
  fun `updates the result after sync`() {
    val file = prepare(generatedDependency())
    assertThat(check(file)).isTrue()

    fixture.testBazel.sync { targets(mainTarget, ccLibrary("//lib:dependency")) }

    assertThat(check(file)).isFalse()
  }

  @Test
  fun `does not suggest generation for an unmapped file`() {
    val file = prepare(generatedDependency())
    fixture.testBazel.sync { targets(generatedDependency()) }

    assertThat(check(file)).isFalse()
  }

  @Test
  fun `updates the result when the unresolved includes change`() {
    val file = prepare(generatedDependency(), unresolved = emptySet())
    assertThat(check(file)).isFalse()
    unresolvedIncludes.value = setOf("missing.h")
    assertThat(check(file)).isTrue()

    unresolvedIncludes.value = emptySet()

    assertThat(check(file)).isFalse()
  }

  @ParameterizedTest
  @ValueSource(booleans = [false, true])
  fun `treats a missing implicit include as an unresolved include`(generated: Boolean) {
    val file = prepareImplicitInclude(
      header = "Generated.h",
      dependency = ccLibrary("//lib:dependency") { hdrs("Generated.h", generated = true) },
    )
    if (generated) writeOutput("Generated.h")

    assertThat(check(file)).isEqualTo(!generated)
  }

  @Test
  fun `does not treat an implicit include on disk as unresolved`() {
    val file = prepareImplicitInclude(header = "Present.h", dependency = generatedDependency())
    writeOutput("Present.h")

    assertThat(check(file)).isFalse()
  }

  @Test
  fun `requires missing generated code for a missing implicit include`() {
    val file = prepareImplicitInclude(header = "Missing.h", dependency = ccLibrary("//lib:dependency") { srcs("Dependency.cpp") })

    assertThat(check(file)).isFalse()
  }

  @Test
  fun `ignores implicit includes without a known compiler`() {
    val file = prepareImplicitInclude(
      header = "Generated.h",
      dependency = ccLibrary("//lib:dependency") { hdrs("Generated.h", generated = true) },
      compiler = null,
    )

    assertThat(check(file)).isFalse()
  }

  @Test
  fun `reads implicit includes in the spelling of the compiler`() {
    val file = prepareImplicitInclude(
      header = "Generated.h",
      dependency = ccLibrary("//lib:dependency") { hdrs("Generated.h", generated = true) },
      compiler = MSVCCompilerKind,
    )

    assertThat(check(file)).isFalse()
  }

  @Test
  fun `uses the include directory from copts for a present header`() {
    val file = addMainFile(text = "int main() {}", compiler = GCCCompilerKind)
    fixture.testBazel.writeFile("config/Present.h", "#pragma once")
    val dependency = generatedDependency()
    val main = ccLibrary("//app:main") {
      srcs("Main.cpp")
      hdrs("config/Present.h")
      copts("-Iconfig", "-include", "Present.h")
      deps(dependency)
    }
    fixture.testBazel.sync { targets(main, dependency) }
    unresolvedIncludes.value = emptySet()

    assertThat(check(file)).isFalse()
  }

  @ParameterizedTest
  @ValueSource(booleans = [false, true])
  fun `finds an implicit include with clang isysroot`(hasGeneralSysroot: Boolean) {
    val file = addMainFile(text = "int main() {}", compiler = ClangCompilerKind)
    val present = fixture.testBazel.writeFile("sdk/config/Present.h", "#pragma once")
    val sysroot = present.parent.parent.path
    val dependency = generatedDependency()
    val main = ccLibrary("//app:main") {
      srcs("Main.cpp")
      hdrs("sdk/config/Present.h")
      copts("-isysroot", sysroot)
      if (hasGeneralSysroot) copts("--sysroot=$sysroot/other")
      copts("-I=/config", "-include", "Present.h")
      deps(dependency)
    }
    fixture.testBazel.sync { targets(main, dependency) }
    unresolvedIncludes.value = emptySet()

    assertThat(check(file)).isFalse()
  }

  @Test
  fun `finds an implicit include in a sysroot relative directory`() {
    val file = addMainFile(text = "int main() {}", compiler = GCCCompilerKind)
    val present = fixture.testBazel.writeFile("sdk/config/Present.h", "#pragma once")
    val sysroot = present.parent.parent.path
    val dependency = generatedDependency()
    val main = ccLibrary("//app:main") {
      srcs("Main.cpp")
      hdrs("sdk/config/Present.h")
      copts("--sysroot=$sysroot", "-I=/config", "-include", "Present.h")
      deps(dependency)
    }
    fixture.testBazel.sync { targets(main, dependency) }
    unresolvedIncludes.value = emptySet()

    assertThat(check(file)).isFalse()
  }

  @Test
  fun `uses each target's own language for a shared header`() {
    val file = fixture.addFileToProject("Shared.h", "#pragma once")
    commitConfigurations {
      for ((index, language) in listOf(CLanguageKind.C, CLanguageKind.CPP).withIndex()) {
        val id = CcResolveConfiguration.Identifier(index, WorkspaceConfigurationId.of("test")).encode()
        addConfiguration(id, "config$index").addSource(file.virtualFile, language)
          .setCompiler(GCCCompilerKind, null, null)
      }
    }

    val dependency = generatedDependency()
    val cTarget = ccLibrary("//app:c_lib") {
      srcs("main.c", "Shared.h")
      cxxopts("-include", "OnlyForCpp.h")
      deps(dependency)
    }
    val cppTarget = ccLibrary("//app:cpp_lib") {
      srcs("main.cc", "Shared.h")
    }
    fixture.testBazel.sync { targets(cTarget, cppTarget, dependency) }
    unresolvedIncludes.value = emptySet()

    assertThat(check(file)).isFalse()
  }

  @Test
  fun `checks a generated header supplied by the C++ toolchain switches`() {
    val header = OutputLocation.Output(TEST_OUTPUT_ROOT, "Generated.h").toExecrootPath()
    val file = addMainFile(text = "int main() {}", compiler = GCCCompilerKind)
    val toolchain = CcProjectBuilder().ccToolchain { label("//tools:cc") }
    val dependency = ccLibrary("//lib:dep") { hdrs("Generated.h", generated = true) }
    val main = ccLibrary("//app:main") {
      srcs("Main.cpp")
      deps(DependencyLabelKind.TOOLCHAIN, toolchain)
      deps(dependency)
    }
    fixture.testBazel.sync { targets(main, dependency, toolchain) }
    storeCompilerInfo(toolchain, cppSwitches = listOf("-include", header))
    unresolvedIncludes.value = emptySet()

    assertThat(check(file)).isTrue()
  }

  @Test
  fun `uses the configuration of the target identifier before the fallbacks`() {
    val header = OutputLocation.Output(TEST_OUTPUT_ROOT, "Generated.h").toExecrootPath()
    val file = fixture.addFileToProject("Shared.h", "#pragma once")
    val toolchain = CcProjectBuilder().ccToolchain { label("//tools:cc") }
    val dependency = ccLibrary("//lib:dep") { hdrs("Generated.h", generated = true) }
    val main = ccLibrary("//app:main") {
      srcs("main.cc", "Shared.h")
      conlyopts("-include", header)
      deps(DependencyLabelKind.TOOLCHAIN, toolchain)
      deps(dependency)
    }
    fixture.testBazel.sync { targets(main, dependency, toolchain) }
    storeCompilerInfo(toolchain)
    val snapshot = fixture.project.workspaceSnapshotOrNull!!
    val target = snapshot.targets.findTargetByKey(main.key)!!
    val compiler = checkNotNull(CcTargetUtils.findCompiler(fixture.project, snapshot, target)) {
      "No compiler settings for ${target.key}"
    }
    val equivalenceClass = CcTargetUtils.toResolveEquivalenceClass(target, compiler)!!
    val identifier = CcResolveConfiguration.Identifier(equivalenceClass.hashCode(), equivalenceClass.configuration)
    commitConfigurations {
      addConfiguration(identifier.encode(), "target").addSource(file.virtualFile, CLanguageKind.C)
        .setCompiler(GCCCompilerKind, null, null)
      val otherId = CcResolveConfiguration.Identifier(identifier.hashCode + 1, identifier.configurationId).encode()
      addConfiguration(otherId, "other").addSource(file.virtualFile, CLanguageKind.CPP)
        .setCompiler(GCCCompilerKind, null, null)
    }
    unresolvedIncludes.value = emptySet()

    assertThat(check(file)).isTrue()
  }

  private fun storeCompilerInfo(toolchain: BuildTarget, cppSwitches: List<String> = emptyList()) {
    fixture.testBazel.updateWorkspaceModel { storage ->
      storage.addEntity(
        CcToolchainCompilerInfoEntity(
          _toolchainKey = WorkspaceModelTargetKey.of(toolchain.key),
          cCompilerPath = "/usr/bin/gcc",
          cCompilerKindId = GCCCompilerKind.id.toString(),
          cppCompilerPath = "/usr/bin/g++",
          cppCompilerKindId = GCCCompilerKind.id.toString(),
          cSwitches = emptyList(),
          cppSwitches = cppSwitches,
          compilerName = "gcc",
          environment = emptyMap(),
          builtinIncludes = emptyList(),
          entitySource = BazelProjectEntitySource,
        ),
      )
    }
  }

  /** Syncs a main target that implicitly includes the output [header], with no unresolved `#include` in the file. */
  private fun prepareImplicitInclude(header: String, dependency: BuildTarget, compiler: OCCompilerKind? = GCCCompilerKind): PsiFile {
    val file = addMainFile(text = "int main() {}", compiler = compiler)
    val main = ccLibrary("//app:main") {
      srcs("Main.cpp")
      copts("-include", OutputLocation.Output(TEST_OUTPUT_ROOT, header).toExecrootPath())
      deps(dependency)
    }
    fixture.testBazel.sync { targets(main, dependency) }
    unresolvedIncludes.value = emptySet()
    return file
  }

  private fun generatedDependency(label: String = "//lib:dependency"): BuildTarget =
    ccLibrary(label) { srcs("Generated.cpp", generated = true) }

  private fun ccLibrary(label: String, declare: CcTargetBuilder.() -> Unit = {}): BuildTarget =
    CcProjectBuilder().ccLibrary {
      label(label)
      declare()
    }

  private fun prepare(
    vararg dependencies: BuildTarget,
    unresolved: Set<String>? = setOf("missing.h"),
  ): PsiFile {
    val file = addMainFile()
    fixture.testBazel.sync { targets(mainTarget, *dependencies) }
    unresolvedIncludes.value = unresolved
    return file
  }

  private fun addMainFile(text: String = "#include \"missing.h\"\nint main() {}", compiler: OCCompilerKind? = null): PsiFile {
    val file = fixture.addFileToProject("Main.cpp", text)
    commitConfigurations {
      val id = CcResolveConfiguration.Identifier(0, WorkspaceConfigurationId.of("test")).encode()
      val source = addConfiguration(id, "test").addSource(file.virtualFile, CLanguageKind.CPP)
      if (compiler != null) source.setCompiler(compiler, null, null)
    }
    return file
  }

  private fun commitConfigurations(declare: OCWorkspace.ModifiableModel.() -> Unit) {
    val model = OCWorkspace.getInstance(fixture.project).getModifiableModel(CC_CLIENT_KEY, true)
    try {
      model.declare()
      model.preCommit()
      timeoutRunBlocking { model.commitAndContribute() }
    } finally {
      Disposer.dispose(model)
    }
  }

  private fun writeOutput(path: String) {
    val output = fixture.project.targetStorage.resolveExecrootOutputLocation(OutputLocation.Output(TEST_OUTPUT_ROOT, path))!!
    fixture.testBazel.writeFile(output)
  }

  private fun check(file: PsiFile): Boolean =
    runReadActionBlocking { checker.hasUnresolvedImport(fixture.project, file) }
}
