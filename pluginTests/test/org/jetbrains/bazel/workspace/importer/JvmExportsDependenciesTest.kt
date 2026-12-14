package org.jetbrains.bazel.workspace.importer

import com.intellij.testFramework.junit5.TestApplication
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import org.jetbrains.bazel.commons.RepoMappingDisabled
import org.jetbrains.bazel.commons.RuleType
import org.jetbrains.bazel.commons.TargetKind
import org.jetbrains.bazel.label.DependencyLabel
import org.jetbrains.bazel.label.DependencyLabelKind
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.sync.JavaLanguageClass
import org.jetbrains.bazel.sync.workspace.languages.java.JavaWorkspaceSyncConfig
import org.jetbrains.bazel.sync.workspace.languages.jvm.JvmBuildTarget
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import org.jetbrains.bazel.test.framework.testproject.TestTargetBuilder
import org.jetbrains.bazel.test.framework.testproject.buildTarget
import org.jetbrains.bazel.test.framework.testproject.javaLibrary
import org.jetbrains.bazel.test.framework.testproject.kotlinLibrary
import org.jetbrains.bazel.workspace.model.test.framework.resolveTestLocation
import org.jetbrains.bsp.protocol.BuildTarget
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

private const val EXPORTED = "//:exported"
private const val EXPORTER = "//:exporter"
private const val CONSUMER = "//:consumer"

@TestApplication
class JvmExportsDependenciesTest {

  @ParameterizedTest
  @ValueSource(strings = ["kt_jvm_library", "java_library", "scala_library"])
  fun `target with sources does not see a target that is only in its exports, and its dependent sees it`(kind: String) {
    val dependencies = resolveDependencies(
      library(kind, EXPORTED) { srcs("Exported.kt") },
      library(kind, EXPORTER) {
        srcs("Exporter.kt")
        exports(EXPORTED)
      },
      library(kind, CONSUMER) {
        srcs("Consumer.kt")
        deps(EXPORTER)
      },
    )

    dependencies.of(EXPORTER) shouldContainExactlyInAnyOrder emptyList()
    dependencies.of(CONSUMER) shouldContainExactlyInAnyOrder listOf(exportedDependency(EXPORTER), exportedDependency(EXPORTED))
  }

  @ParameterizedTest
  @ValueSource(strings = ["kt_jvm_library", "java_library"])
  fun `target sees target that is in its deps and in its exports`(kind: String) {
    val dependencies = resolveDependencies(
      library(kind, EXPORTED) { srcs("Exported.kt") },
      library(kind, EXPORTER) {
        srcs("Exporter.kt")
        deps(EXPORTED)
        exports(EXPORTED)
      },
      library(kind, CONSUMER) {
        srcs("Consumer.kt")
        deps(EXPORTER)
      },
    )

    dependencies.of(EXPORTER) shouldContainExactlyInAnyOrder listOf(exportedDependency(EXPORTED))
    dependencies.of(CONSUMER) shouldContainExactlyInAnyOrder listOf(exportedDependency(EXPORTER))
  }

  @ParameterizedTest
  @ValueSource(strings = ["kt_jvm_library", "java_library"])
  fun `aggregator target without sources keeps its exports, and its dependent gets no copy of them`(kind: String) {
    val dependencies = resolveDependencies(
      library(kind, EXPORTED) { srcs("Exported.kt") },
      library(kind, EXPORTER) { exports(EXPORTED) },
      library(kind, CONSUMER) {
        srcs("Consumer.kt")
        deps(EXPORTER)
      },
    )

    dependencies.of(EXPORTER) shouldContainExactlyInAnyOrder listOf(exportedDependency(EXPORTED))
    dependencies.of(CONSUMER) shouldContainExactlyInAnyOrder listOf(exportedDependency(EXPORTER))
  }

  @ParameterizedTest
  @ValueSource(strings = ["jvm_library", "_jvm_library_jps", "custom_jvm_library"])
  fun `custom rule with non-bazel meaning of export works`(kind: String) {
    val dependencies = resolveDependencies(
      javaLibrary(EXPORTED) { srcs("Exported.java") },
      library(kind, EXPORTER) {
        srcs("Exporter.kt")
        exports(EXPORTED)
      },
    )

    dependencies.of(EXPORTER) shouldContainExactlyInAnyOrder listOf(exportedDependency(EXPORTED))
  }

  private fun exportedDependency(label: String): DependencyLabel =
    DependencyLabel(WorkspaceTargetKey(label = Label.parse(label)), DependencyLabelKind.EXPORTED_COMPILE_TIME)

  private fun library(kind: String, label: String, declare: TestTargetBuilder.() -> Unit): BuildTarget =
    when (kind) {
      "kt_jvm_library" -> kotlinLibrary(label, declare)
      "java_library" -> javaLibrary(label, declare)
      else -> buildTarget(label, TargetKind(kind = kind, ruleType = RuleType.LIBRARY, languageClasses = setOf(JavaLanguageClass.JAVA))) {
        data(JvmBuildTarget())
        declare()
      }
    }

  private fun resolveDependencies(vararg targets: BuildTarget): Map<Label, List<DependencyLabel>> {
    val targetsByKey = targets.associateBy { it.key }
    val resolver = JvmBuildTargetResolver(
      allTargets = targetsByKey,
      targetsToImport = targetsByKey,
      javaSyncConfig = JavaWorkspaceSyncConfig(testSourcesPatterns = emptyList(), excludeCompiledSourceCodeInsideJars = false),
      repoMapping = RepoMappingDisabled,
      resolveLocation = ::resolveTestLocation,
      resolveExecrootLocation = ::resolveTestLocation,
    )
    val builder = DependencyBuilder(targets.toList(), resolver.resolveAll(), RepoMappingDisabled)
    return targets.associate { it.key.label to builder.resolve(it).dependencies }
  }

  private fun Map<Label, List<DependencyLabel>>.of(label: String): List<DependencyLabel> = getValue(Label.parse(label))
}
