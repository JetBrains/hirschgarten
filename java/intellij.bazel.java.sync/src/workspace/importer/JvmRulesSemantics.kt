package org.jetbrains.bazel.workspace.importer

import org.jetbrains.annotations.ApiStatus

@ApiStatus.Internal
object JvmRulesSemantics {
  private val commonJvmRuleKinds = setOf(
    "java_library",
    "java_binary",
    "java_test",
    "kt_jvm_library",
    "kt_jvm_binary",
    "kt_jvm_test",
    "scala_library",
    "scala_binary",
    "scala_test",
    "intellij_plugin_debug_target",
  )

  // TODO: Ultimate monorepo specifics. Drop shortly
  private val ultimateJvmLibraryKinds = setOf("jvm_library", "_jvm_library_jps")
  private val ultimateResourceKinds = setOf("jvm_resources", "_resourcegroup_jps")

  val wellKnownTargetKinds: Set<String> = listOf(commonJvmRuleKinds, ultimateJvmLibraryKinds, ultimateResourceKinds)
    .flatten().toHashSet()

  // well-known rule has a well-known behavior, sync does not guess it from the outputs of the target
  fun isWellKnown(kind: String): Boolean = kind in wellKnownTargetKinds

  // by default bazel doesn't add targets from `export` attributes to `deps`,
  // in contrast to intellij where `export` dependency always add itself to target `deps`
  fun hidesExportsFromOwnSources(kind: String): Boolean =
    isWellKnown(kind) && (kind !in ultimateJvmLibraryKinds) && (kind !in ultimateResourceKinds)

  fun exportsModuleDependencies(kind: String): Boolean = kind !in ultimateJvmLibraryKinds

  fun supportsStrictDependencies(kind: String): Boolean = kind !in ultimateJvmLibraryKinds

  // rule includes the generated libraries as dependencies, they must be exported, but the aspect does not report this
  // https://bazel.build/reference/be/protocol-buffer#proto_library_args
  fun exportsAllDependencies(kind: String): Boolean = kind == "java_proto_library"

  // when only `javaProvider.fullCompileJarsList` contains meaningful dependencies
  fun keepsClasspathInFullCompileJars(kind: String): Boolean = kind == "scala_proto_library"

  // resource-only target never produces output jars worth indexing
  fun isResourcesOnly(kind: String): Boolean = kind.endsWith("_resources")
}
