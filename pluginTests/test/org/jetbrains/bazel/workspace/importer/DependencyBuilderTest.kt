package org.jetbrains.bazel.workspace.importer

import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.commons.RepoMappingDisabled
import org.jetbrains.bazel.commons.RuleType
import org.jetbrains.bazel.commons.TargetKind
import org.jetbrains.bazel.label.DependencyLabel
import org.jetbrains.bazel.label.DependencyLabelKind
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.sync.JavaLanguageClass
import org.jetbrains.bazel.sync.workspace.languages.jvm.JvmBuildTarget
import org.jetbrains.bazel.sync.workspace.languages.jvm.JvmDependency
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceAspectIds
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceConfigurationId
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import org.jetbrains.bazel.test.framework.target.TestBuildTarget
import org.jetbrains.bazel.test.framework.target.withKey
import org.jetbrains.bazel.workspace.model.test.framework.createTestBuildTarget
import org.jetbrains.bsp.protocol.BuildTarget
import org.jetbrains.bsp.protocol.OutputLocationCollection
import org.jetbrains.bsp.protocol.StrictDependencyCheckedType
import org.junit.jupiter.api.Test

class DependencyBuilderTest {
  private val resolvedByKey = mutableMapOf<WorkspaceTargetKey, JvmResolvedTarget>()

  @Test
  fun `should resolve no deps for a target with no jvm dependencies`() {
    val target = jvmTarget(
      label = "//target",
      jvmDependencies = emptyList(),
    )

    val resolved = listOf(target).resolveDeps(target)

    resolved.dependencies shouldBe emptyList()
    resolved.strictDependenciesCheck shouldBe StrictDependencyCheckedType.OFF
    resolved.strictDependencies shouldBe emptyList()
  }

  @Test
  fun `should resolve a module dependency and promote COMPILE to EXPORTED_COMPILE_TIME for non-jvm_library kinds`() {
    val depLabel = Label.parse("//other")
    val target = jvmTarget(
      label = "//target",
      jvmDependencies = listOf(JvmDependency.ModuleDependency(DependencyLabel(depLabel.asKey()))),
    )

    val resolved = listOf(target).resolveDeps(target)

    resolved.dependencies shouldContainExactlyInAnyOrder listOf(
      DependencyLabel(depLabel.asKey(), kind = DependencyLabelKind.EXPORTED_COMPILE_TIME),
    )
  }

  @Test
  fun `a shadowed library adds the producer module and keeps the library dependency`() {
    val libLabel = Label.parse("//lib")
    val producer = Label.parse("//producer")
    val target = jvmTarget(
      label = "//target",
      jvmDependencies = listOf(JvmDependency.LibraryDependency(DependencyLabel(libLabel.asKey()))),
    )

    val resolved = listOf(target).resolveDeps(
      target,
      libraryShadowedProducers = mapOf(libLabel.asKey() to listOf(producer.asKey())),
    )

    // The producer module replaces the shadowed jar. The library dependency stays
    // for the remaining jars. A library replaced in full holds no jars and is
    // absent from the project libraries, so its dependency then resolves to nothing.
    resolved.dependencies shouldContainExactlyInAnyOrder listOf(
      DependencyLabel(producer.asKey(), DependencyLabelKind.EXPORTED_COMPILE_TIME),
      DependencyLabel(libLabel.asKey(), DependencyLabelKind.EXPORTED_COMPILE_TIME),
    )
  }

  @Test
  fun `should resolve a module dependency without exporting it for jvm_library kind (monorepo special case)`() {
    val depLabel = Label.parse("//other")
    val target = jvmTarget(
      label = "//target",
      kind = "jvm_library",
      jvmDependencies = listOf(JvmDependency.ModuleDependency(DependencyLabel(depLabel.asKey()))),
    )

    val resolved = listOf(target).resolveDeps(target)

    resolved.dependencies shouldContainExactlyInAnyOrder listOf(
      DependencyLabel(depLabel.asKey(), kind = DependencyLabelKind.COMPILE),
    )
  }

  @Test
  fun `should resolve a module dependency without exporting it for _jvm_library_jps kind (monorepo special case)`() {
    val depLabel = Label.parse("//other")
    val target = jvmTarget(
      label = "//target",
      kind = "_jvm_library_jps",
      jvmDependencies = listOf(JvmDependency.ModuleDependency(DependencyLabel(depLabel.asKey()))),
    )

    val resolved = listOf(target).resolveDeps(target)

    resolved.dependencies shouldContainExactlyInAnyOrder listOf(
      DependencyLabel(depLabel.asKey(), kind = DependencyLabelKind.COMPILE),
    )
  }

  @Test
  fun `should always export library dependencies regardless of target kind`() {
    val libLabel = Label.parse("//lib")
    val target = jvmTarget(
      label = "//target",
      kind = "jvm_library",
      jvmDependencies = listOf(JvmDependency.LibraryDependency(DependencyLabel(libLabel.asKey()))),
    )

    val resolved = listOf(target).resolveDeps(target)

    resolved.dependencies shouldContainExactlyInAnyOrder listOf(
      DependencyLabel(libLabel.asKey(), kind = DependencyLabelKind.EXPORTED_COMPILE_TIME),
    )
  }

  @Test
  fun `should preserve RUNTIME and EXPORTED_COMPILE_TIME kinds on incoming dependencies`() {
    val runtimeLabel = Label.parse("//runtime")
    val exportedLabel = Label.parse("//exported")
    val target = jvmTarget(
      label = "//target",
      jvmDependencies = listOf(
        JvmDependency.ModuleDependency(DependencyLabel(runtimeLabel.asKey(), kind = DependencyLabelKind.RUNTIME)),
        JvmDependency.ModuleDependency(DependencyLabel(exportedLabel.asKey(), kind = DependencyLabelKind.EXPORTED_COMPILE_TIME)),
      ),
    )

    val resolved = listOf(target).resolveDeps(target)

    resolved.dependencies shouldContainExactlyInAnyOrder listOf(
      DependencyLabel(runtimeLabel.asKey(), kind = DependencyLabelKind.RUNTIME),
      DependencyLabel(exportedLabel.asKey(), kind = DependencyLabelKind.EXPORTED_COMPILE_TIME),
    )
  }

  @Test
  fun `should fall back to target_dependencies when there is no JvmBuildTarget`() {
    val depLabel = Label.parse("//other")
    val target = createTestBuildTarget(
      id = Label.parse("//target"),
      dependencies = listOf(DependencyLabel(depLabel.asKey())),
    )

    val resolved = listOf(target).resolveDeps(target)

    resolved.dependencies shouldContainExactlyInAnyOrder listOf(
      DependencyLabel(depLabel.asKey(), kind = DependencyLabelKind.COMPILE),
    )
  }

  @Test
  fun `strictDependenciesCheck should be OFF when target is not in workspace`() {
    val target = TestBuildTarget(
      key = WorkspaceTargetKey(label = Label.parse("@external//some:target")),
      dependencies = emptyList(),
      kind = TargetKind(
        kind = "java_library",
        ruleType = RuleType.LIBRARY,
        languageClasses = setOf(JavaLanguageClass.JAVA),
      ),
      sources = OutputLocationCollection.EMPTY,
      resources = OutputLocationCollection.EMPTY,
      data = listOf(
        JvmBuildTarget(
          checkStrictDependencies = StrictDependencyCheckedType.WARNING,
        ),
      ),
    )

    val resolved = listOf(target).resolveDeps(target)

    resolved.strictDependenciesCheck shouldBe StrictDependencyCheckedType.OFF
  }

  @Test
  fun `strictDependenciesCheck should reflect JvmBuildTarget setting when target is in workspace`() {
    val target = jvmTarget(
      label = "//target",
      checkStrictDependencies = StrictDependencyCheckedType.WARNING,
    )

    val resolved = listOf(target).resolveDeps(target)

    resolved.strictDependenciesCheck shouldBe StrictDependencyCheckedType.WARNING
  }

  @Test
  fun `strictDependencies should be the transitive closure of EXPORTED_COMPILE_TIME dependencies`() {
    // a -> b -> c, where all are exported and a has strict deps on
    val a = Label.parse("//a")
    val b = Label.parse("//b")
    val c = Label.parse("//c")
    val targetA = jvmTarget(
      label = a.toString(),
      checkStrictDependencies = StrictDependencyCheckedType.WARNING,
      jvmDependencies = listOf(
        JvmDependency.ModuleDependency(
          DependencyLabel(
            b.asKey(),
            kind = DependencyLabelKind.EXPORTED_COMPILE_TIME,
          ),
        ),
      ),
    )
    val targetB = jvmTarget(
      label = b.toString(),
      jvmDependencies = listOf(
        JvmDependency.ModuleDependency(
          DependencyLabel(
            c.asKey(),
            kind = DependencyLabelKind.EXPORTED_COMPILE_TIME,
          ),
        ),
      ),
    )
    val targetC = jvmTarget(label = c.toString())

    val resolved = listOf(targetA, targetB, targetC).resolveDeps(targetA)

    resolved.strictDependenciesCheck shouldBe StrictDependencyCheckedType.WARNING
    resolved.strictDependencies shouldContainExactlyInAnyOrder listOf(b, c)
  }

  @Test
  fun `library-shadow module dependencies are not propagated through the exported-deps closure`() {
    val x = Label.parse("//x")
    val a = Label.parse("//a")
    val b = Label.parse("//b")
    val libB = Label.parse("//libB")
    val targetX = jvmTarget(
      label = x.toString(),
      checkStrictDependencies = StrictDependencyCheckedType.WARNING,
      jvmDependencies = listOf(
        JvmDependency.ModuleDependency(DependencyLabel(a.asKey(), kind = DependencyLabelKind.EXPORTED_COMPILE_TIME)),
      ),
    )
    // //a reaches //b only through a jdeps library that shadows the //b source module
    val targetA = jvmTarget(
      label = a.toString(),
      jvmDependencies = listOf(JvmDependency.LibraryDependency(DependencyLabel(libB.asKey()))),
    )
    val targetB = jvmTarget(label = b.toString())

    val resolved = listOf(targetX, targetA, targetB).resolveDeps(
      targetX,
      libraryShadowedProducers = mapOf(libB.asKey() to listOf(b.asKey())),
    )

    resolved.strictDependencies shouldContainExactlyInAnyOrder listOf(a)
  }

  @Test
  fun `strictDependencies should follow each direct dependency through its exported-deps closure`() {
    // a -> b (compile, NOT exported); b -> c (exported).
    // strict deps for a is "what a transitively pulls through b's API": [b] plus everything b exports = [b, c].
    val a = Label.parse("//a")
    val b = Label.parse("//b")
    val c = Label.parse("//c")
    val targetA = jvmTarget(
      label = a.toString(),
      checkStrictDependencies = StrictDependencyCheckedType.WARNING,
      jvmDependencies = listOf(JvmDependency.ModuleDependency(DependencyLabel(b.asKey()))),
    )
    val targetB = jvmTarget(
      label = b.toString(),
      jvmDependencies = listOf(
        JvmDependency.ModuleDependency(
          DependencyLabel(
            c.asKey(),
            kind = DependencyLabelKind.EXPORTED_COMPILE_TIME,
          ),
        ),
      ),
    )
    val targetC = jvmTarget(label = c.toString())

    val resolved = listOf(targetA, targetB, targetC).resolveDeps(targetA)

    resolved.strictDependencies shouldContainExactlyInAnyOrder listOf(b, c)
  }

  @Test
  fun `strictDependencies should not follow non-exported dependencies transitively`() {
    // a -> b (compile, NOT exported); b -> c (compile, NOT exported).
    // strict deps for a is [b] only, c is not in b's exported closure.
    val a = Label.parse("//a")
    val b = Label.parse("//b")
    val c = Label.parse("//c")
    val targetA = jvmTarget(
      label = a.toString(),
      checkStrictDependencies = StrictDependencyCheckedType.WARNING,
      jvmDependencies = listOf(JvmDependency.ModuleDependency(DependencyLabel(b.asKey()))),
    )
    val targetB = jvmTarget(
      label = b.toString(),
      jvmDependencies = listOf(JvmDependency.ModuleDependency(DependencyLabel(c.asKey()))),
    )
    val targetC = jvmTarget(label = c.toString())

    val resolved = listOf(targetA, targetB, targetC).resolveDeps(targetA)

    resolved.strictDependencies shouldContainExactlyInAnyOrder listOf(b)
  }

  @Test
  fun `export-only dependency moves from exporting target to its dependents`() {
    // app -> exporter (deps)
    // exporter -> exported (exports only)
    val app = Label.parse("//app")
    val exporter = Label.parse("//exporter")
    val exported = Label.parse("//exported")
    val targetApp = jvmTarget(
      label = app.toString(),
      jvmDependencies = listOf(JvmDependency.ModuleDependency(DependencyLabel(exporter.asKey()))),
    )
    val targetExporter = jvmTarget(
      label = exporter.toString(),
      jvmDependencies = listOf(
        JvmDependency.ModuleDependency(DependencyLabel(exported.asKey(), DependencyLabelKind.EXPORT_ONLY)),
      ),
    )
    val targetExported = jvmTarget(label = exported.toString())
    val builder = DependencyBuilder(listOf(targetApp, targetExporter, targetExported), resolvedByKey, RepoMappingDisabled)

    builder.resolve(targetExporter).dependencies shouldBe emptyList()
    builder.resolve(targetApp).dependencies shouldContainExactlyInAnyOrder listOf(
      DependencyLabel(exporter.asKey(), DependencyLabelKind.EXPORTED_COMPILE_TIME),
      DependencyLabel(exported.asKey(), DependencyLabelKind.EXPORTED_COMPILE_TIME),
    )
  }

  @Test
  fun `dependents get export-only dependencies of chain of exports`() {
    // app -> a (deps)
    // a -> b (exports only)
    // b -> c (exports only)
    val app = Label.parse("//app")
    val a = Label.parse("//a")
    val b = Label.parse("//b")
    val c = Label.parse("//c")
    val targetApp = jvmTarget(
      label = app.toString(),
      jvmDependencies = listOf(JvmDependency.ModuleDependency(DependencyLabel(a.asKey()))),
    )
    val targetA = jvmTarget(
      label = a.toString(),
      jvmDependencies = listOf(JvmDependency.ModuleDependency(DependencyLabel(b.asKey(), DependencyLabelKind.EXPORT_ONLY))),
    )
    val targetB = jvmTarget(
      label = b.toString(),
      jvmDependencies = listOf(JvmDependency.LibraryDependency(DependencyLabel(c.asKey(), DependencyLabelKind.EXPORT_ONLY))),
    )
    val builder = DependencyBuilder(listOf(targetApp, targetA, targetB), resolvedByKey, RepoMappingDisabled)

    builder.resolve(targetA).dependencies shouldBe emptyList()
    builder.resolve(targetApp).dependencies shouldContainExactlyInAnyOrder listOf(
      DependencyLabel(a.asKey(), DependencyLabelKind.EXPORTED_COMPILE_TIME),
      DependencyLabel(b.asKey(), DependencyLabelKind.EXPORTED_COMPILE_TIME),
      DependencyLabel(c.asKey(), DependencyLabelKind.EXPORTED_COMPILE_TIME),
    )
  }

  @Test
  fun `export-only dependencies of a target are not its strict dependencies`() {
    // a -> b (deps)
    // a -> c (exports only)
    // b -> d (exported)
    val a = Label.parse("//a")
    val b = Label.parse("//b")
    val c = Label.parse("//c")
    val d = Label.parse("//d")
    val targetA = jvmTarget(
      label = a.toString(),
      checkStrictDependencies = StrictDependencyCheckedType.ERROR,
      jvmDependencies = listOf(
        JvmDependency.ModuleDependency(DependencyLabel(b.asKey())),
        JvmDependency.ModuleDependency(DependencyLabel(c.asKey(), DependencyLabelKind.EXPORT_ONLY)),
      ),
    )
    val targetB = jvmTarget(
      label = b.toString(),
      jvmDependencies = listOf(JvmDependency.ModuleDependency(DependencyLabel(d.asKey(), DependencyLabelKind.EXPORTED_COMPILE_TIME))),
    )
    val targetC = jvmTarget(label = c.toString())
    val targetD = jvmTarget(label = d.toString())

    val resolved = listOf(targetA, targetB, targetC, targetD).resolveDeps(targetA)

    resolved.strictDependencies shouldContainExactlyInAnyOrder listOf(b, d)
  }

  @Test
  fun `dependency in both deps and exports stays on the target and is not copied to its dependents`() {
    val app = Label.parse("//app")
    val exporter = Label.parse("//exporter")
    val exported = Label.parse("//exported")
    val targetApp = jvmTarget(
      label = app.toString(),
      jvmDependencies = listOf(JvmDependency.ModuleDependency(DependencyLabel(exporter.asKey()))),
    )
    val targetExporter = jvmTarget(
      label = exporter.toString(),
      jvmDependencies = listOf(
        JvmDependency.ModuleDependency(DependencyLabel(exported.asKey())),
        JvmDependency.ModuleDependency(DependencyLabel(exported.asKey(), DependencyLabelKind.EXPORT_ONLY)),
      ),
    )
    val builder = DependencyBuilder(listOf(targetApp, targetExporter), resolvedByKey, RepoMappingDisabled)

    builder.resolve(targetExporter).dependencies shouldContainExactlyInAnyOrder listOf(
      DependencyLabel(exported.asKey(), DependencyLabelKind.EXPORTED_COMPILE_TIME),
    )
    builder.resolve(targetApp).dependencies shouldContainExactlyInAnyOrder listOf(
      DependencyLabel(exporter.asKey(), DependencyLabelKind.EXPORTED_COMPILE_TIME),
    )
  }

  private fun Label.asKey(): WorkspaceTargetKey = WorkspaceTargetKey(label = this)

  @Test
  fun `strictDependencies are resolved per configuration when one label has several configurations`() {
    val a = Label.parse("//a")
    val b = Label.parse("//b")
    val c = Label.parse("//c")
    val normalConfig = WorkspaceConfigurationId.of("00000f1")
    val execConfig = WorkspaceConfigurationId.of("00000f2")
    val aNormal = jvmTarget(
      label = a.toString(),
      checkStrictDependencies = StrictDependencyCheckedType.WARNING,
      jvmDependencies = listOf(JvmDependency.ModuleDependency(DependencyLabel(b.asKey()))),
      configuration = normalConfig,
    )
    val aExec = jvmTarget(
      label = a.toString(),
      checkStrictDependencies = StrictDependencyCheckedType.WARNING,
      jvmDependencies = listOf(JvmDependency.ModuleDependency(DependencyLabel(c.asKey()))),
      configuration = execConfig,
    )
    val targetB = jvmTarget(label = b.toString())
    val targetC = jvmTarget(label = c.toString())

    val builder = DependencyBuilder(listOf(aNormal, aExec, targetB, targetC), resolvedByKey, RepoMappingDisabled)

    builder.resolve(aNormal).strictDependencies shouldContainExactlyInAnyOrder listOf(b)
    builder.resolve(aExec).strictDependencies shouldContainExactlyInAnyOrder listOf(c)
  }

  private fun List<BuildTarget>.resolveDeps(
    target: BuildTarget,
    libraryShadowedProducers: Map<WorkspaceTargetKey, List<WorkspaceTargetKey>> = emptyMap(),
  ): DependencyBuilder.Resolved =
    DependencyBuilder(this, resolvedByKey, RepoMappingDisabled, libraryShadowedProducers).resolve(target)

  private fun jvmTarget(
    label: String,
    kind: String = "java_library",
    ruleType: RuleType = RuleType.LIBRARY,
    jvmDependencies: List<JvmDependency> = emptyList(),
    checkStrictDependencies: StrictDependencyCheckedType = StrictDependencyCheckedType.OFF,
    configuration: WorkspaceConfigurationId = WorkspaceConfigurationId.EMPTY,
  ): BuildTarget {
    val base = createTestBuildTarget(
      id = Label.parse(label),
      kind = TargetKind(
        kind = kind,
        ruleType = ruleType,
        languageClasses = setOf(JavaLanguageClass.JAVA),
      ),
      data = listOf(
        JvmBuildTarget(
          checkStrictDependencies = checkStrictDependencies,
        ),
      ),
    )
    val target =
      if (configuration == WorkspaceConfigurationId.EMPTY) {
        base
      }
      else {
        base.withKey(WorkspaceTargetKey(label = Label.parse(label), configuration = configuration))
      }
    val strippedKey = target.key.copy(aspectIds = WorkspaceAspectIds.EMPTY)
    resolvedByKey[strippedKey] = JvmResolvedTarget(
      key = strippedKey,
      libraries = emptyList(),
      jvmDependencies = jvmDependencies,
      javaHome = null,
      javaVersion = "",
    )
    return target
  }
}
