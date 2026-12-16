package org.jetbrains.bazel.workspace.importer

import com.intellij.java.workspace.entities.javaSettings
import com.intellij.platform.workspace.jps.entities.ContentRootEntity
import com.intellij.platform.workspace.jps.entities.LibraryEntity
import com.intellij.platform.workspace.jps.entities.ModuleDependency
import com.intellij.platform.workspace.jps.entities.ModuleEntity
import com.intellij.platform.workspace.jps.entities.SourceRootEntity
import com.intellij.platform.workspace.storage.MutableEntityStorage
import com.intellij.platform.workspace.storage.entities
import com.intellij.platform.workspace.storage.impl.url.toVirtualFileUrl
import com.intellij.testFramework.common.timeoutRunBlocking
import com.intellij.testFramework.junit5.RegistryKey
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.commons.RepoMappingDisabled
import org.jetbrains.bazel.commons.RuleType
import org.jetbrains.bazel.commons.TargetKind
import org.jetbrains.bazel.config.BazelFeatureFlags
import org.jetbrains.bazel.label.DependencyLabel
import org.jetbrains.bazel.label.DependencyLabelKind
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.magicmetamodel.formatAsModuleName
import org.jetbrains.bazel.sync.JavaLanguageClass
import org.jetbrains.bazel.sync.workspace.importer.GlobalNamingContextBuilder
import org.jetbrains.bazel.sync.workspace.languages.jvm.JvmBuildTarget
import org.jetbrains.bazel.sync.workspace.languages.jvm.JvmDependency
import org.jetbrains.bazel.sync.workspace.languages.jvm.KotlinBuildTarget
import org.jetbrains.bazel.sync.workspace.languages.jvm.extractJvmBuildTarget
import org.jetbrains.bazel.sync.workspace.snapshot.FileToTargetMap
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceAspectIds
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceConfigurationId
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.target.withKey
import org.jetbrains.bazel.test.framework.target.withTags
import org.jetbrains.bazel.test.framework.testproject.bazelInfo
import org.jetbrains.bazel.test.framework.testproject.outputResolver
import org.jetbrains.bazel.test.framework.testproject.testBazelProjectFixture
import org.jetbrains.bazel.test.framework.testproject.testFileToTargetMap
import org.jetbrains.bazel.test.framework.testproject.virtualFileUrlManager
import org.jetbrains.bazel.test.framework.testproject.workspaceRoot
import org.jetbrains.bazel.workspace.ProjectViewGlobSet
import org.jetbrains.bazel.workspace.model.test.framework.createTestBuildTarget
import org.jetbrains.bazel.workspace.model.test.framework.testLocations
import org.jetbrains.bazel.workspacemodel.entities.BazelProjectEntitySource
import org.jetbrains.bsp.protocol.BuildTarget
import org.jetbrains.bsp.protocol.LibraryItem
import org.jetbrains.bsp.protocol.OutputLocation
import org.jetbrains.bsp.protocol.StringsCollection
import org.jetbrains.bsp.protocol.id
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

private val FOO_BAR: Label = Label.parse("//foo:bar")

@BazelTestApplication
internal class JvmTargetEntitiesBuilderTest {
  private val testBazel by testBazelProjectFixture()

  private val storage = MutableEntityStorage.create()

  private val projectLocationResolver by lazy { testBazel.bazelInfo.outputResolver() }

  @Test
  fun `writes a single java module with no sources or resources`() = timeoutRunBlocking {
    val target = createTestBuildTarget(
      id = Label.parse("//foo"),
      kind = TargetKind(kind = "java_library", ruleType = RuleType.LIBRARY, languageClasses = setOf(JavaLanguageClass.JAVA)),
    )

    runImport(targets = listOf(target))

    val modules = storage.entities<ModuleEntity>().toList()
    check(modules.size == 1) { "expected 1 module, got ${modules.size}: $modules" }
    check(modules[0].name == target.id.formatAsModuleNameTest()) {
      "unexpected module name ${modules[0].name}"
    }
  }

  @Test
  fun `writes a java module with one source root`() = timeoutRunBlocking {

    val sourcePath = testBazel.workspaceRoot.resolve("src/Foo.java")
    sourcePath.toFile().parentFile.mkdirs()
    sourcePath.toFile().writeText("class Foo {}")
    val target = createTestBuildTarget(
      id = Label.parse("//foo"),
      kind = TargetKind(kind = "java_library", ruleType = RuleType.LIBRARY, languageClasses = setOf(JavaLanguageClass.JAVA)),
      sources = listOf(sourcePath),
    )

    runImport(targets = listOf(target))

    val modules = storage.entities<ModuleEntity>().toList()
    check(modules.size == 1) { "expected 1 module, got ${modules.size}" }
    val sourceRoots = storage.entities<SourceRootEntity>().toList()
    check(sourceRoots.isNotEmpty()) { "expected at least one source root" }
  }

  @Test
  fun `merges a source into its conventional root`(): Unit = timeoutRunBlocking {
    val javaRoot = testBazel.workspaceRoot.resolve("svc/src/main/java")
    val sourcePath = javaRoot.resolve("com/acme").createDirectories().resolve("Foo.java")
    sourcePath.writeText("package com.acme; class Foo {}")
    val target = createTestBuildTarget(
      id = Label.parse("//svc"),
      kind = TargetKind(kind = "java_library", ruleType = RuleType.LIBRARY, languageClasses = setOf(JavaLanguageClass.JAVA)),
      sources = listOf(sourcePath),
    )

    runImport(targets = listOf(target))

    storage.entities<SourceRootEntity>().map { it.url }.toList()
      .shouldContainExactlyInAnyOrder(javaRoot.toVirtualFileUrl(testBazel.virtualFileUrlManager))
  }

  @Test
  fun `a source shared by a test target and a binary target gets production roots only`(): Unit = timeoutRunBlocking {
    val sourceDirectory = testBazel.workspaceRoot.resolve("mixed/src").createDirectories()
    val sharedPath = sourceDirectory.resolve("SharedSource.java").apply { writeText("class SharedSource {}") }
    val testPath = sourceDirectory.resolve("JavaTest.java").apply { writeText("class JavaTest {}") }
    val mainPath = sourceDirectory.resolve("Main.java").apply { writeText("class Main {}") }
    val testTarget = createTestBuildTarget(
      id = Label.parse("//mixed:test"),
      kind = TargetKind(kind = "java_test", ruleType = RuleType.TEST, languageClasses = setOf(JavaLanguageClass.JAVA)),
      sources = listOf(testPath, sharedPath),
    )
    val binaryTarget = createTestBuildTarget(
      id = Label.parse("//mixed:binary"),
      kind = TargetKind(kind = "java_binary", ruleType = RuleType.BINARY, languageClasses = setOf(JavaLanguageClass.JAVA)),
      sources = listOf(mainPath, sharedPath),
    )
    val fileToTargets = testFileToTargetMap(
      targets = mapOf(
        sharedPath to listOf(testTarget.key, binaryTarget.key),
        testPath to listOf(testTarget.key),
        mainPath to listOf(binaryTarget.key),
      ),
    )

    runImport(targets = listOf(testTarget, binaryTarget), fileToTargets = fileToTargets)

    val rootTypes = storage.entities<SourceRootEntity>().toList().groupBy({ it.url }, { it.rootTypeId })
    rootTypes[sharedPath.toVirtualFileUrl(testBazel.virtualFileUrlManager)] shouldBe listOf(JAVA_SOURCE_ROOT_TYPE, JAVA_SOURCE_ROOT_TYPE)
    rootTypes[testPath.toVirtualFileUrl(testBazel.virtualFileUrlManager)] shouldBe listOf(JAVA_TEST_SOURCE_ROOT_TYPE)
  }

  @Test
  fun `writes libraries and modules referencing them`() = timeoutRunBlocking {
    val libLabel = Label.parse("//libfoo")
    val libraryItem = LibraryItem(
      key = WorkspaceTargetKey(label = libLabel),
      ijars = emptyList(),
      jars = listOf(Path("/dep/foo.jar")),
      sourceJars = emptyList(),
      mavenCoordinates = null,
      containsInternalJars = false,
    )
    val target = createTestBuildTarget(
      id = Label.parse("//app"),
      kind = TargetKind(kind = "java_library", ruleType = RuleType.LIBRARY, languageClasses = setOf(JavaLanguageClass.JAVA)),
      dependencies = listOf(
        DependencyLabel(targetKey = WorkspaceTargetKey(label = libLabel), kind = DependencyLabelKind.COMPILE),
      ),
      data = listOf(JvmBuildTarget()),
    )

    val appKey = target.key.copy(aspectIds = WorkspaceAspectIds.EMPTY)
    runImport(
      targets = listOf(target),
      resolved = mapOf(appKey to JvmResolvedTarget(appKey, listOf(libraryItem), emptyList(), null, "")),
    )

    check(storage.entities<LibraryEntity>().any()) { "expected a library entity" }
    check(storage.entities<ModuleEntity>().any()) { "expected a module entity" }
  }

  // BAZEL-3205 grouping logic in SourceRootBuilder.write() only fires when this flag is off.
  @Test
  @RegistryKey(key = BazelFeatureFlags.MERGE_SOURCE_ROOTS, value = "false")
  fun `groups sources sharing a parent directory under one content root`() = timeoutRunBlocking {
    val srcDir = testBazel.workspaceRoot.resolve("src/main")
    Files.createDirectories(srcDir)
    val fooPath = srcDir.resolve("Foo.java")
    val barPath = srcDir.resolve("Bar.java")
    fooPath.writeText("class Foo {}")
    barPath.writeText("class Bar {}")
    val target = createTestBuildTarget(
      id = Label.parse("//foo"),
      kind = TargetKind(kind = "java_library", ruleType = RuleType.LIBRARY, languageClasses = setOf(JavaLanguageClass.JAVA)),
      sources = listOf(fooPath, barPath),
    )

    runImport(targets = listOf(target))

    val contentRoots = storage.entities<ContentRootEntity>().toList()
    check(contentRoots.size == 1) {
      "expected 1 content root, got ${contentRoots.size}: ${contentRoots.map { it.url }}"
    }
    check(contentRoots[0].url == srcDir.toVirtualFileUrl(testBazel.virtualFileUrlManager)) {
      "expected content root URL ${srcDir.toVirtualFileUrl(testBazel.virtualFileUrlManager)}, got ${contentRoots[0].url}"
    }
    check(contentRoots[0].sourceRoots.size == 2) {
      "expected 2 source roots under the shared content root, got ${contentRoots[0].sourceRoots.size}"
    }
  }

  @Test
  @RegistryKey(key = BazelFeatureFlags.MERGE_SOURCE_ROOTS, value = "false")
  fun `keeps separate content roots for sources in different parent directories`() = timeoutRunBlocking {
    val mainDir = testBazel.workspaceRoot.resolve("src/main")
    val testDir = testBazel.workspaceRoot.resolve("src/test")
    Files.createDirectories(mainDir)
    Files.createDirectories(testDir)
    val mainPath = mainDir.resolve("Foo.java")
    val testPath = testDir.resolve("Bar.java")
    mainPath.writeText("class Foo {}")
    testPath.writeText("class Bar {}")
    val target = createTestBuildTarget(
      id = Label.parse("//foo"),
      kind = TargetKind(kind = "java_library", ruleType = RuleType.LIBRARY, languageClasses = setOf(JavaLanguageClass.JAVA)),
      sources = listOf(mainPath, testPath),
    )

    runImport(targets = listOf(target))

    val contentRoots = storage.entities<ContentRootEntity>().toList()
    val urls = contentRoots.map { it.url }.toSet()
    val expected = setOf(
      mainDir.toVirtualFileUrl(testBazel.virtualFileUrlManager),
      testDir.toVirtualFileUrl(testBazel.virtualFileUrlManager),
    )
    check(urls == expected) { "expected content root URLs $expected, got $urls" }
    for (cr in contentRoots) {
      check(cr.sourceRoots.size == 1) {
        "expected exactly one source root under ${cr.url}, got ${cr.sourceRoots.size}"
      }
    }
  }

  @Test
  @RegistryKey(key = BazelFeatureFlags.MERGE_SOURCE_ROOTS, value = "false")
  fun `places content root at the source path when the source lives directly under projectBasePath`() = timeoutRunBlocking {
    val sourcePath = testBazel.workspaceRoot.resolve("Foo.java")
    sourcePath.writeText("class Foo {}")
    val target = createTestBuildTarget(
      id = Label.parse("//foo"),
      kind = TargetKind(kind = "java_library", ruleType = RuleType.LIBRARY, languageClasses = setOf(JavaLanguageClass.JAVA)),
      sources = listOf(sourcePath),
    )

    runImport(targets = listOf(target))

    val contentRoots = storage.entities<ContentRootEntity>().toList()
    check(contentRoots.size == 1) { "expected 1 content root, got ${contentRoots.size}" }
    check(contentRoots[0].url == sourcePath.toVirtualFileUrl(testBazel.virtualFileUrlManager)) {
      "expected content root at source path ${sourcePath.toVirtualFileUrl(testBazel.virtualFileUrlManager)}, " +
      "got ${contentRoots[0].url}"
    }
  }

  private fun Label.formatAsModuleNameTest(): String = this.formatAsModuleName(RepoMappingDisabled)

  @Test
  fun `disambiguates module names for a label imported under multiple configurations`(): Unit = timeoutRunBlocking {
    val label = Label.parse("//foo")
    val kind = TargetKind(kind = "java_library", ruleType = RuleType.LIBRARY, languageClasses = setOf(JavaLanguageClass.JAVA))
    val normal = createTestBuildTarget(id = label, kind = kind)
      .withKey(WorkspaceTargetKey(label = label, configuration = WorkspaceConfigurationId.of("00000f1")))
    val exec = createTestBuildTarget(id = label, kind = kind)
      .withKey(WorkspaceTargetKey(label = label, configuration = WorkspaceConfigurationId.of("00000f2")))

    runImport(targets = listOf(normal, exec))

    val names = storage.entities<ModuleEntity>().toList().map { it.name }.toSet()
    val base = label.formatAsModuleNameTest()
    names shouldContainExactlyInAnyOrder setOf("$base-00000f1", "$base-00000f2")
  }

  @Test
  fun `a label with a single configuration keeps its plain module name`() = timeoutRunBlocking {
    val label = Label.parse("//foo")
    val target = createTestBuildTarget(id = label)
      .withKey(WorkspaceTargetKey(label = label, configuration = WorkspaceConfigurationId.of("00000f1")))

    runImport(targets = listOf(target))

    val names = storage.entities<ModuleEntity>().toList().map { it.name }
    names shouldContainExactly listOf(label.formatAsModuleNameTest())
  }

  @Test
  fun `dependency resolves to the module of its exact configuration`(): Unit = timeoutRunBlocking {
    val foo = Label.parse("//foo")
    val kind = TargetKind(kind = "java_library", ruleType = RuleType.LIBRARY, languageClasses = setOf(JavaLanguageClass.JAVA))
    val fooNormal = createTestBuildTarget(id = foo, kind = kind)
      .withKey(WorkspaceTargetKey(label = foo, configuration = WorkspaceConfigurationId.of("00000f1")))
    val fooExec = createTestBuildTarget(id = foo, kind = kind)
      .withKey(WorkspaceTargetKey(label = foo, configuration = WorkspaceConfigurationId.of("00000f2")))
    val app = createTestBuildTarget(
      id = Label.parse("//app"),
      kind = kind,
      dependencies = listOf(
        DependencyLabel(
          targetKey = WorkspaceTargetKey(label = foo, configuration = WorkspaceConfigurationId.of("00000f2")),
          kind = DependencyLabelKind.COMPILE,
        ),
      ),
    )

    runImport(targets = listOf(fooNormal, fooExec, app))

    val appModule = storage.entities<ModuleEntity>().toList().single { it.name == Label.parse("//app").formatAsModuleNameTest() }
    val moduleDeps = appModule.dependencies.filterIsInstance<ModuleDependency>().map { it.module.name }
    val fooBase = foo.formatAsModuleNameTest()
    moduleDeps shouldContain "$fooBase-00000f2"
    moduleDeps shouldNotContain "$fooBase-00000f1"
  }

  @Test
  fun `merges aspect variants so a provider carried only by the aspect variant survives`(): Unit = timeoutRunBlocking {
    val label = Label.parse("//proto")
    val kind = TargetKind(kind = "java_library", ruleType = RuleType.LIBRARY, languageClasses = setOf(JavaLanguageClass.JAVA))
    val sourcePath = testBazel.workspaceRoot.resolve("Proto.java")
    sourcePath.writeText("class Proto {}")
    val bare = createTestBuildTarget(id = label, kind = kind, sources = listOf(sourcePath))
    val withProvider = createTestBuildTarget(
      id = label,
      kind = kind,
      data = listOf(JvmBuildTarget()),
    ).withKey(WorkspaceTargetKey(label = label, aspectIds = WorkspaceAspectIds.of(listOf("//proto:proto_aspect"))))

    val protoKey = WorkspaceTargetKey(label = label)
    runImport(
      targets = listOf(bare, withProvider),
      resolved = mapOf(protoKey to JvmResolvedTarget(protoKey, emptyList(), emptyList(), null, "11")),
    )

    val modules = storage.entities<ModuleEntity>().toList()
    modules shouldHaveSize 1
    modules.single().javaSettings?.languageLevelId.shouldNotBeNull()
  }

  @Test
  fun `merges JvmBuildTarget data from two aspect variants of the same target`(): Unit = timeoutRunBlocking {
    val foo = Label.parse("//foo")
    val a = Label.parse("//a")
    val b = Label.parse("//b")
    val kind = TargetKind(kind = "java_library", ruleType = RuleType.LIBRARY, languageClasses = setOf(JavaLanguageClass.JAVA))
    val depA = createTestBuildTarget(id = a, kind = kind)
    val depB = createTestBuildTarget(id = b, kind = kind)
    val variantA = createTestBuildTarget(
      id = foo,
      kind = kind,
      dependencies = listOf(DependencyLabel(WorkspaceTargetKey(label = a))),
      data = listOf(JvmBuildTarget()),
    ).withKey(WorkspaceTargetKey(label = foo, aspectIds = WorkspaceAspectIds.of(listOf("//foo:aspect_a"))))
    val variantB = createTestBuildTarget(
      id = foo,
      kind = kind,
      dependencies = listOf(DependencyLabel(WorkspaceTargetKey(label = b))),
      data = listOf(JvmBuildTarget()),
    ).withKey(WorkspaceTargetKey(label = foo, aspectIds = WorkspaceAspectIds.of(listOf("//foo:aspect_b"))))

    runImport(targets = listOf(depA, depB, variantA, variantB))

    val fooModule = storage.entities<ModuleEntity>().toList().single { it.name == foo.formatAsModuleNameTest() }
    val moduleDeps = fooModule.dependencies.filterIsInstance<ModuleDependency>().map { it.module.name }
    moduleDeps shouldContain a.formatAsModuleNameTest()
    moduleDeps shouldContain b.formatAsModuleNameTest()
  }

  @Test
  fun `keeps the full jar for a library whose key carries a propagated aspect id`(): Unit = timeoutRunBlocking {
    val label = Label.parse("//gen")
    val kind = TargetKind(kind = "java_library", ruleType = RuleType.LIBRARY, languageClasses = setOf(JavaLanguageClass.JAVA))
    // a custom aspect carries the JavaInfo, so only the aspect variant holds the jars. See `custom_aspect_codegen`
    val aspectKey = WorkspaceTargetKey(label = label, aspectIds = WorkspaceAspectIds.of(listOf("//gen:defs.bzl%gen_aspect")))
    val target = createTestBuildTarget(id = label, kind = kind, data = listOf(JvmBuildTarget())).withKey(aspectKey)
    val libraryItem = LibraryItem(
      key = aspectKey,
      ijars = listOf(Path("/gen/gen-hjar.jar")),
      jars = listOf(Path("/gen/gen.jar")),
      sourceJars = listOf(Path("/gen/gen-src.jar")),
      mavenCoordinates = null,
      containsInternalJars = true,
    )

    // `JvmImportPlan` strips the aspect ids from the target key, so `ImportContext` has to strip before the lookup
    val strippedKey = WorkspaceTargetKey(label = label)
    runImport(
      targets = listOf(target),
      resolved = mapOf(strippedKey to JvmResolvedTarget(strippedKey, listOf(libraryItem), emptyList(), null, "")),
    )

    val roots = storage.entities<LibraryEntity>().toList().single().roots.map { it.url.url }
    roots shouldContain "jar:///gen/gen.jar!/"
    roots shouldNotContain "jar:///gen/gen-hjar.jar!/"
  }

  @Test
  fun `a library dependency shadowing a source module becomes a exported module dependency`(): Unit = timeoutRunBlocking {
    val kind = TargetKind(kind = "java_library", ruleType = RuleType.LIBRARY, languageClasses = setOf(JavaLanguageClass.JAVA))
    val producer = Label.parse("//producer")
    val producerJar = Path("/out/producer.jar")
    // producer is an in-scope source module whose output jar is reached by //app only through a jdeps library
    val producerTarget = createTestBuildTarget(
      id = producer,
      kind = kind,
      sources = listOf(Path("/base/dir/Producer.java")),
      data = listOf(JvmBuildTarget(outputInterfaceJars = testLocations(listOf(producerJar)))),
    )
    val shadowLibraryKey = WorkspaceTargetKey(label = Label.parse("//producer-jdeps-lib"))
    val shadowLibrary = LibraryItem(
      key = shadowLibraryKey,
      ijars = emptyList(),
      jars = listOf(producerJar),
      sourceJars = emptyList(),
      mavenCoordinates = null,
      containsInternalJars = false,
    )
    val app = createTestBuildTarget(
      id = Label.parse("//app"),
      kind = kind,
      data = listOf(JvmBuildTarget()),
    )

    val producerKey = producerTarget.key.copy(aspectIds = WorkspaceAspectIds.EMPTY)
    val appKey = app.key.copy(aspectIds = WorkspaceAspectIds.EMPTY)
    runImport(
      targets = listOf(producerTarget, app),
      resolved = mapOf(
        producerKey to JvmResolvedTarget(producerKey, emptyList(), emptyList(), null, ""),
        appKey to JvmResolvedTarget(
          key = appKey,
          libraries = listOf(shadowLibrary),
          jvmDependencies = listOf(JvmDependency.LibraryDependency(DependencyLabel(shadowLibraryKey))),
          javaHome = null,
          javaVersion = "",
        ),
      ),
    )

    val appModule = storage.entities<ModuleEntity>().toList().single { it.name == Label.parse("//app").formatAsModuleNameTest() }
    val dep = appModule.dependencies.filterIsInstance<ModuleDependency>().single { it.module.name == producer.formatAsModuleNameTest() }
    dep.exported shouldBe true
  }

  @Test
  fun `a rules_kotlin module name derived from the label does not rename the module`(): Unit = timeoutRunBlocking {
    runImport(targets = listOf(kotlinTarget(FOO_BAR, moduleName = "foo-bar")))

    moduleNames() shouldContainExactly listOf(FOO_BAR.formatAsModuleNameTest())
  }

  @Test
  fun `a rules_kotlin module name derived from a root package label does not rename the module`(): Unit = timeoutRunBlocking {
    val root = Label.parse("//:bar")
    runImport(targets = listOf(kotlinTarget(root, moduleName = "-bar")))

    moduleNames() shouldContainExactly listOf(root.formatAsModuleNameTest())
  }

  @Test
  fun `an explicitly set rules_kotlin module name renames the module`(): Unit = timeoutRunBlocking {
    runImport(targets = listOf(kotlinTarget(FOO_BAR, moduleName = "explicit.module.name")))

    moduleNames() shouldContainExactly listOf("explicit.module.name")
  }

  @Test
  fun `a derived rules_kotlin module name does not add the test suffix to a test target`(): Unit = timeoutRunBlocking {
    runImport(targets = listOf(kotlinTarget(FOO_BAR, moduleName = "foo-bar", isTestOnly = true)))

    moduleNames() shouldContainExactly listOf(FOO_BAR.formatAsModuleNameTest())
  }

  @Test
  fun `an explicitly set rules_kotlin module name adds the test suffix to a test target`(): Unit = timeoutRunBlocking {
    runImport(targets = listOf(kotlinTarget(FOO_BAR, moduleName = "explicit.module.name", isTestOnly = true)))

    moduleNames() shouldContainExactly listOf("explicit.module.name-test")
  }

  @Test
  fun `the ide-module-name tag wins over a rules_kotlin module name`(): Unit = timeoutRunBlocking {
    val target = kotlinTarget(FOO_BAR, moduleName = "explicit.module.name")
      .withTags(listOf("ide-module-name=tagged.module.name"))

    runImport(targets = listOf(target))

    moduleNames() shouldContainExactly listOf("tagged.module.name")
  }

  @Test
  fun `a rules_kotlin module name derived from an associate label does not rename the module`(): Unit = timeoutRunBlocking {
    val associate = Label.parse("//:friend")
    val target = kotlinTarget(Label.parse("//:consumer"), moduleName = "-friend", associates = listOf(associate))

    runImport(targets = listOf(target, kotlinTarget(associate, moduleName = "-friend")))

    moduleNames() shouldContainExactlyInAnyOrder listOf(
      Label.parse("//:consumer").formatAsModuleNameTest(),
      associate.formatAsModuleNameTest(),
    )
  }

  private fun moduleNames(): List<String> = storage.entities<ModuleEntity>().toList().map { it.name }

  private fun kotlinTarget(
    label: Label,
    moduleName: String,
    isTestOnly: Boolean = false,
    associates: List<Label> = emptyList(),
  ): BuildTarget =
    createTestBuildTarget(
      id = label,
      kind = TargetKind(kind = "kt_jvm_library", ruleType = RuleType.LIBRARY, languageClasses = setOf(JavaLanguageClass.KOTLIN)),
      data = listOf(
        JvmBuildTarget(),
        KotlinBuildTarget(
          languageVersion = null,
          apiVersion = null,
          kotlincOptions = StringsCollection.EMPTY,
          associates = associates.map { WorkspaceTargetKey(label = it) },
          moduleName = moduleName,
        ),
      ),
      isTestOnly = isTestOnly,
    )

  private fun resolveProjectLocation(location: OutputLocation): Path? = projectLocationResolver.resolve(location)

  private suspend fun runImport(
    targets: List<BuildTarget>,
    resolved: Map<WorkspaceTargetKey, JvmResolvedTarget> = defaultResolved(targets),
    fileToTargets: FileToTargetMap = FileToTargetMap.EMPTY,
  ) {
    val plan = JvmImportPlan(rawTargets = targets, jvmResolved = resolved, resolveLocation = ::resolveProjectLocation)
    val naming = GlobalNamingContextBuilder.create(RepoMappingDisabled)
      .apply { plan.declareNames(this) }
      .build()
    val ctx = ImportContext(
      plan = plan,
      naming = naming,
      jvmResolved = resolved,
      repoMapping = RepoMappingDisabled,
      projectName = "test-project",
      projectBasePath = testBazel.workspaceRoot,
      defaultJdkName = null,
      testSourcesGlob = ProjectViewGlobSet.of(testBazel.workspaceRoot, emptyList()),
      fileToTargets = fileToTargets,
      virtualFileUrlManager = testBazel.virtualFileUrlManager,
      entitySource = BazelProjectEntitySource,
      excludeCompiledSourceCodeInsideJars = true,
      currentCompiledSourceExcludeEntity = null,
      resolveLocation = ::resolveProjectLocation,
    )
    // JvmTargetEntitiesBuilder writes ctx.libraries (sourced from the resolver) in its phase 0
    JvmTargetEntitiesBuilder(ctx).writeAll(storage)
  }

  private fun defaultResolved(targets: List<BuildTarget>): Map<WorkspaceTargetKey, JvmResolvedTarget> {
    val moduleKeys = targets.filter { extractJvmBuildTarget(it) != null }.map { it.key.copy(aspectIds = WorkspaceAspectIds.EMPTY) }.toSet()
    return targets.filter { extractJvmBuildTarget(it) != null }
      .groupBy { it.key.copy(aspectIds = WorkspaceAspectIds.EMPTY) }
      .mapValues { (key, group) ->
        val jvmDeps = group.flatMap { t ->
          t.dependencies.map { dep ->
            if (dep.targetKey.copy(aspectIds = WorkspaceAspectIds.EMPTY) in moduleKeys) JvmDependency.ModuleDependency(dep)
            else JvmDependency.LibraryDependency(dep)
          }
        }.distinct()
        JvmResolvedTarget(key = key, libraries = emptyList(), jvmDependencies = jvmDeps, javaHome = null, javaVersion = "")
      }
  }
}
