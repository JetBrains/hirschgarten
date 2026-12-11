@file:Suppress("ReplacePutWithAssignment", "ReplaceGetOrSet")

package org.jetbrains.bazel.target

import com.github.benmanes.caffeine.cache.Caffeine
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.toNioPathOrNull
import com.intellij.platform.util.coroutines.flow.mapStateIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.commons.RepoMapping
import org.jetbrains.bazel.commons.RuleType
import org.jetbrains.bazel.commons.getLocalRepositories
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.languages.starlark.repomapping.toCanonicalLabelOrThis
import org.jetbrains.bazel.languages.starlark.repomapping.toShortString
import org.jetbrains.bazel.sync.workspace.DefaultOutputLocationResolver
import org.jetbrains.bazel.sync.workspace.persistence.WorkspaceSnapshotService
import org.jetbrains.bazel.sync.workspace.snapshot.TARGET_KEY_COMPARATOR
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceAspectIds
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceConfiguration
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceConfigurationId
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceSnapshot
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import org.jetbrains.bsp.protocol.BuildTarget
import org.jetbrains.bsp.protocol.BuildTargetData
import org.jetbrains.bsp.protocol.BuildTargetInfo
import org.jetbrains.bsp.protocol.OutputLocation
import org.jetbrains.bsp.protocol.OutputLocationResolver
import org.jetbrains.bsp.protocol.isManual
import java.nio.file.Path

private data object EmptyBuildTargetData : BuildTargetData

@ApiStatus.Internal
class CachedSnapshotView(val snapshot: WorkspaceSnapshot) {
  val label2Key: Map<Label, WorkspaceTargetKey>
  val outputLocationResolver: OutputLocationResolver

  init {
    val rootTargets = snapshot.targetGraph.rootTargets.toHashSet()
    this.label2Key = snapshot.targets.allTargetInfos()
      .groupBy { it.key.label }
      .map { (label, targets) ->
        // prioritize top-level targets, otherwise pick first target
        val target = targets.asSequence()
                       .map { it.key }
                       .sortedWith(TARGET_KEY_COMPARATOR)
                       .firstOrNull { target -> target in rootTargets } ?: targets.first().key
        return@map label to target
      }
      .toMap()
    this.outputLocationResolver = DefaultOutputLocationResolver.createExecrootResolving(snapshot.bazelInfo)
  }

  private val target2Info: Map<WorkspaceTargetKey, BuildTargetInfo> =
    snapshot.targets.allTargetInfos()
      .associateBy { it.key }

  val infos: List<BuildTargetInfo> = target2Info.values.toList()

  /**
   * All keys of a label: one for each configuration and set of aspects of the label.
   * The map also has the keys beyond the import depth, for example the key of a target in a transition.
   */
  val label2AllKeys: Map<Label, List<WorkspaceTargetKey>> by lazy {
    snapshot.targets.allTargetInfos().map { it.key }.groupBy { it.label }
  }

  val label2Info: Map<Label, BuildTargetInfo> =
    label2Key.mapNotNull { (label, key) -> target2Info[key]?.let { label to it } }.toMap()

  val shortLabels: List<String> by lazy {
    infos.map { it.id.toShortString(snapshot.repoMapping) }
  }

  val executableShortLabels: List<String> by lazy {
    infos.filter { it.kind.isExecutable }
      .map { it.id.toShortString(snapshot.repoMapping) }
  }

  val allTestableInfos: List<BuildTargetInfo> by lazy {
    infos.filter { it.kind.ruleType == RuleType.TEST && !it.isManual }
  }

  fun targetsForPath(path: Path): List<Label> =
    snapshot.fileToTarget.getTargetsByFile(path)
      .map { it.label }
      .distinct()

  fun targetKeysForPath(path: Path): List<WorkspaceTargetKey> =
    snapshot.fileToTarget.getTargetsByFile(path)
      .map { if (it.aspectIds == WorkspaceAspectIds.EMPTY) it else it.copy(aspectIds = WorkspaceAspectIds.EMPTY) }
      .distinct()

  fun executableTargetsFor(label: Label): List<Label> =
    label.toCanonicalLabelOrThis(snapshot.repoMapping)?.let { snapshot.executableTargets.executableTargetsFor(it) }.orEmpty()

  // small data cache to accelerate repeated bulk reads of the same target data
  private val dataCache = Caffeine.newBuilder()
    .maximumSize(64)
    .build<Pair<Label, Class<*>>, BuildTargetData>()

  fun <T : BuildTargetData> data(label: Label, type: Class<T>): T? {
    val cached = dataCache.get(label to type) {
      val key = label2Key[label] ?: return@get EmptyBuildTargetData
      snapshot.targets.findTargetData(key, type) ?: EmptyBuildTargetData
    }
    return if (cached === EmptyBuildTargetData) {
      null
    }
    else {
      type.cast(cached)
    }
  }
}

@Service(Service.Level.PROJECT)
@ApiStatus.Internal
class TargetStorage(private val project: Project, private val coroutineScope: CoroutineScope) {
  private val snapshotService = project.service<WorkspaceSnapshotService>()

  val views: StateFlow<CachedSnapshotView> = snapshotService.snapshot.mapStateIn(coroutineScope) {
    CachedSnapshotView(it)
  }

  suspend fun awaitLoaded() {
    snapshotService.currentSnapshot() // force load
    // compare with the latest snapshot: `views` is conflated and can skip the one that `currentSnapshot()` returned
    views.first { it.snapshot === snapshotService.snapshot.value }
  }

  private fun view(): CachedSnapshotView = views.value

  internal fun canonicalLabel(label: Label): Label? = label.toCanonicalLabelOrThis(project)

  val allTargetShortLabels: List<String>
    get() = view().shortLabels

  val allExecutableTargetLabels: List<String>
    get() = view().executableShortLabels

  /**
   * Maps [file] to all keys of each label in [targets], as the sync maps a file in an unconditional source list.
   * A file in a source list that depends on the configuration also gets the keys of the other configurations until the next sync.
   */
  fun addFileToTargetIdEntry(file: Path, targets: Collection<Label>) {
    val view = view()
    view.snapshot.fileToTarget.addMapping(file, targets.flatMap { view.label2AllKeys[it].orEmpty() }.distinct())
  }

  fun removeFileToTargetIdEntry(file: Path) {
    view().snapshot.fileToTarget.removeMapping(file)
  }

  fun allTargets(): Sequence<Label> = view().infos.asSequence().map { it.id }

  fun getTotalTargetCount(): Int = view().infos.size

  /** Returns true after a completed sync, also if the sync imported no targets. */
  fun isSynced(): Boolean = view().snapshot !== WorkspaceSnapshot.EMPTY

  fun getTargetsForPath(path: Path): List<Label> = view().targetsForPath(path)

  fun getTargetsForFile(file: VirtualFile): List<Label> = file.toNioPathOrNull()?.let { getTargetsForPath(it) } ?: emptyList()

  /**
   * Returns the keys of the targets of [path] without their aspect ids.
   * A label has one key for each of its configurations.
   */
  fun getTargetKeysForPath(path: Path): List<WorkspaceTargetKey> = view().targetKeysForPath(path)

  /** Returns [getTargetKeysForPath] of [file]. */
  fun getTargetKeysForFile(file: VirtualFile): List<WorkspaceTargetKey> =
    file.toNioPathOrNull()?.let { getTargetKeysForPath(it) } ?: emptyList()

  fun getConfiguration(id: WorkspaceConfigurationId): WorkspaceConfiguration? = view().snapshot.configurations[id]

  /**
   * Returns the configurations of [label], one for each configuration.
   * The list also has the configurations of the keys beyond the import depth.
   */
  fun getConfigurationIds(label: Label): List<WorkspaceConfigurationId> {
    val view = view()
    val keys = canonicalLabel(label)?.let { view.label2AllKeys[it] } ?: return emptyList()
    return keys.map { it.configuration }.distinct()
  }

  fun getExecutableTargetsForFile(file: VirtualFile): List<Label> {
    val path = file.toNioPathOrNull() ?: return emptyList()
    val view = view()
    val targetsForFile = view.targetsForPath(path)
    return targetsForFile.flatMap { view.executableTargetsFor(it) }.distinct()
  }

  fun getExecutableTargetsForTarget(target: Label): List<Label> = view().executableTargetsFor(target)

  fun isLibrary(target: Label): Boolean = getTargetInfo(target)?.kind?.ruleType == RuleType.LIBRARY

  fun <T : BuildTargetData> getTargetDataForLabel(label: Label, type: Class<T>): T? =
    canonicalLabel(label)?.let { view().data(it, type) }

  fun getTotalFileCount(): Int = view().snapshot.fileToTarget.size

  fun repoMapping(): RepoMapping = view().snapshot.repoMapping

  fun resolveExecrootOutputLocation(location: OutputLocation): Path? =
    view().let { view -> view.outputLocationResolver.resolve(location, view.snapshot.repoMapping.getLocalRepositories()) }
}

@ApiStatus.Internal
inline fun <reified T : BuildTargetData> TargetStorage.getTargetDataForLabel(label: Label): T? = getTargetDataForLabel(label, T::class.java)

@ApiStatus.Internal
fun TargetStorage.getTargetInfo(label: Label): BuildTargetInfo? =
  canonicalLabel(label)?.let { views.value.label2Info[it] }

@ApiStatus.Internal
fun TargetStorage.allTargetInfos(): List<BuildTargetInfo> = views.value.infos

@ApiStatus.Internal
fun TargetStorage.allTestableTargetInfos(): List<BuildTargetInfo> = views.value.allTestableInfos

@ApiStatus.Internal
fun TargetStorage.getBuildTarget(label: Label): BuildTarget? {
  val view = views.value
  val key = canonicalLabel(label)?.let { view.label2Key[it] } ?: return null
  return view.snapshot.targets.findTargetByKey(key)
}

/**
 * Returns all targets of [label], one for each configuration and set of aspects.
 * [getBuildTarget] returns only one of them, and only a target within the import depth.
 */
@ApiStatus.Internal
fun TargetStorage.getBuildTargets(label: Label): List<BuildTarget> {
  val view = views.value
  val keys = canonicalLabel(label)?.let { view.label2AllKeys[it] } ?: return emptyList()
  return keys.mapNotNull { view.snapshot.targets.findTargetByKey(it) }
}

val Project.targetStorage: TargetStorage
  @ApiStatus.Internal
  get() = service<TargetStorage>()
