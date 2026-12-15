package org.jetbrains.bazel.workspace.importer

import com.intellij.openapi.roots.DependencyScope
import com.intellij.platform.workspace.jps.entities.LibraryDependency
import com.intellij.platform.workspace.jps.entities.LibraryId
import com.intellij.platform.workspace.jps.entities.LibraryTableId
import com.intellij.platform.workspace.jps.entities.ModuleDependencyItem
import com.intellij.platform.workspace.storage.SymbolicEntityId
import com.intellij.util.containers.Interner
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.commons.RepoMapping
import org.jetbrains.bazel.label.DependencyLabel
import org.jetbrains.bazel.label.DependencyLabelKind
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.sync.workspace.languages.jvm.JvmDependency
import org.jetbrains.bazel.sync.workspace.languages.jvm.extractJvmBuildTarget
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceAspectIds
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import org.jetbrains.bazel.target.isWorkspace
import org.jetbrains.bsp.protocol.BuildTarget
import org.jetbrains.bsp.protocol.StrictDependencyCheckedType
import com.intellij.platform.workspace.jps.entities.DependencyScope as EntitiesDependencyScope

// RC: those were present in original MMM
private val dependencyInterner: Interner<ModuleDependencyItem> = Interner.createWeakInterner()
private val idInterner: Interner<SymbolicEntityId<*>> = Interner.createWeakInterner()

/**
 * Resolves per-target JVM dependencies (including the strict-dependency export closure).
 *
 * Intended construction lifecycle: one [DependencyBuilder] per import pass, shared across all
 * per-target builds so the strict-dependency closure is memoized once.
 */
// RC: replaces the dependency-resolution and exported-closure slice of `ProjectDetailsToModuleDetailsTransformer`
// (incl. its `DependenciesClosure` memo), plus the `Dependency` wrapper
@ApiStatus.Internal
class DependencyBuilder(
  private val targets: Collection<BuildTarget>,
  private val jvmResolved: Map<WorkspaceTargetKey, JvmResolvedTarget>,
  private val repoMapping: RepoMapping,
  private val libraryShadowedProducers: Map<WorkspaceTargetKey, List<WorkspaceTargetKey>> = emptyMap(),
) {
  private val strictDependencies: Map<WorkspaceTargetKey, List<Label>> = calculateExportedDependenciesTransitiveClosure()
  private val exportsClosures: Map<WorkspaceTargetKey, List<JvmDependency>> by lazy { calculateExportsClosures() }

  data class Resolved(
    val dependencies: List<DependencyLabel>,
    val strictDependenciesCheck: StrictDependencyCheckedType,
    val strictDependencies: List<Label>,
  )

  fun resolve(target: BuildTarget): Resolved {
    val deps = jvmResolved[target.key.stripAspects()]?.classpathDependencies()?.flatMap { dep ->
      // TODO: investigate "experimental_prune_transitive_deps" option in .bazelrc
      when (dep) {
        is JvmDependency.ModuleDependency ->
          if (JvmRulesSemantics.exportsModuleDependencies(target.kind.kind))
            listOf(dep.dependency.export())
          else
            listOf(dep.dependency)

        is JvmDependency.LibraryDependency ->
          redirectLibraryShadow(target.key, dep.dependency).map { it.export() }
      }
    }?.distinct() ?: target.dependencies
    return Resolved(
      dependencies = deps,
      strictDependenciesCheck = checkStrictDependencies(target),
      strictDependencies = strictDependencies[target.key.stripAspects()] ?: emptyList(),
    )
  }

  private fun JvmResolvedTarget.classpathDependencies(): List<JvmDependency> {
    val ownDependencies = jvmDependencies.filterNot { it.isExportOnly }
    val exportsOfDependencies = ownDependencies
      .asSequence()
      .filter { it.dependency.kind != DependencyLabelKind.RUNTIME }
      .map { it.dependency.targetKey.stripAspects() }
      .filterNot { it == key.stripAspects() }
      .flatMap { exportsClosures[it].orEmpty() }
      .map { it.withKind(DependencyLabelKind.COMPILE) }
      .toList()
    return ownDependencies + exportsOfDependencies
  }

  private fun calculateExportsClosures(): Map<WorkspaceTargetKey, List<JvmDependency>> {
    val closures = HashMap<WorkspaceTargetKey, List<JvmDependency>>()

    fun exportsClosure(key: WorkspaceTargetKey): List<JvmDependency> =
      closures.getOrPut(key) {
        val dependencies = jvmResolved[key]?.jvmDependencies ?: return@getOrPut emptyList()
        if (dependencies.none { it.isExportOnly }) {
          return@getOrPut emptyList()
        }
        val ownKeys = dependencies.filterNot { it.isExportOnly || it.dependency.isRuntime }
          .map { it.dependency.targetKey.stripAspects() }
          .toHashSet()
        val exports = dependencies.filter { it.isExportOnly && it.dependency.targetKey.stripAspects() !in ownKeys }
        (exports + exports.flatMap { exportsClosure(it.dependency.targetKey.stripAspects()) }).distinct()
      }

    for (key in jvmResolved.keys) {
      exportsClosure(key.stripAspects())
    }
    return closures
  }

  private fun checkStrictDependencies(target: BuildTarget): StrictDependencyCheckedType {
    if (!target.isWorkspace(repoMapping)) return StrictDependencyCheckedType.OFF
    return extractJvmBuildTarget(target)?.checkStrictDependencies ?: StrictDependencyCheckedType.OFF
  }

  private fun calculateExportedDependenciesTransitiveClosure(): Map<WorkspaceTargetKey, List<Label>> {
    val strictTargets = targets.filter { checkStrictDependencies(it) != StrictDependencyCheckedType.OFF }.map { it.key.stripAspects() }

    fun fDependencies(key: WorkspaceTargetKey, withOwnExports: Boolean): List<DependencyLabel> {
      val resolved = jvmResolved[key] ?: return emptyList()
      return resolved.jvmDependencies
        .filter { withOwnExports || !it.isExportOnly }
        .flatMap { redirectLibraryShadow(key, it.dependency) }
        .filter { it.targetKey.label != key.label /* filter out module dependency on library */ }
        .distinct()
    }

    val exportedDependenciesClosure = DependenciesClosure { key ->
      fDependencies(key, withOwnExports = true).filter { it.exported }.map { it.targetKey.stripAspects() }
    }

    return strictTargets.associateWith { targetKey ->
      fDependencies(targetKey, withOwnExports = false)
        .flatMap { exportedDependenciesClosure[it.targetKey.stripAspects()].map { key -> key.label } + it.targetKey.label }
        .distinct()
    }
  }

  private class DependenciesClosure(val deps: (WorkspaceTargetKey) -> List<WorkspaceTargetKey>) {
    private val cache = HashMap<WorkspaceTargetKey, Set<WorkspaceTargetKey>>()
    operator fun get(key: WorkspaceTargetKey): Set<WorkspaceTargetKey> =
      cache.getOrPut(key) {
        val ds = deps(key)
        ds.toSet() + ds.flatMap { get(it) }
      }
  }

  // Adds a dependency on each source module that produces the library's shadowed
  // jars, and keeps the library dependency for the jars that remain. A library
  // that source modules replace in full holds no jars, so it is absent from the
  // project libraries and its dependency resolves to nothing. A dependency that
  // shadows nothing stays unchanged.
  private fun redirectLibraryShadow(consumer: WorkspaceTargetKey, dep: DependencyLabel): List<DependencyLabel> {
    val producers = libraryShadowedProducers[dep.targetKey] ?: return listOf(dep)
    val moduleDeps = producers
      .filter { it.stripAspects() != consumer.stripAspects() }
      .map { DependencyLabel(targetKey = it, kind = dep.kind) }
    return moduleDeps + dep
  }
}

private val JvmDependency.isExportOnly: Boolean
  get() = dependency.kind == DependencyLabelKind.EXPORT_ONLY

private fun JvmDependency.withKind(kind: DependencyLabelKind): JvmDependency {
  val dependency = dependency.copy(kind = kind)
  return when (this) {
    is JvmDependency.LibraryDependency -> JvmDependency.LibraryDependency(dependency)
    is JvmDependency.ModuleDependency -> JvmDependency.ModuleDependency(dependency)
  }
}

private fun DependencyLabel.export(): DependencyLabel =
  if (this.kind == DependencyLabelKind.COMPILE) this.copy(kind = DependencyLabelKind.EXPORTED_COMPILE_TIME) else this

internal fun WorkspaceTargetKey.stripAspects(): WorkspaceTargetKey = copy(aspectIds = WorkspaceAspectIds.EMPTY)

internal fun toLibraryDependency(
  libraryName: String,
  exported: Boolean,
  scope: DependencyScope = DependencyScope.COMPILE,
): LibraryDependency =
  dependencyInterner.intern(
    LibraryDependency(
      library =
        idInterner.intern(
          LibraryId(
            name = libraryName,
            tableId = LibraryTableId.ProjectLibraryTableId, // treat all libraries as project-level libraries
          ),
        ) as LibraryId,
      exported = exported,
      scope = scope.toEntityDependencyScope(),
    ),
  ) as LibraryDependency

private fun DependencyScope.toEntityDependencyScope(): EntitiesDependencyScope = when (this) {
  DependencyScope.COMPILE -> EntitiesDependencyScope.COMPILE
  DependencyScope.RUNTIME -> EntitiesDependencyScope.RUNTIME
  DependencyScope.PROVIDED -> EntitiesDependencyScope.PROVIDED
  DependencyScope.TEST -> EntitiesDependencyScope.TEST
}
