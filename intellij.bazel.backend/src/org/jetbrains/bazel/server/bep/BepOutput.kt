package org.jetbrains.bazel.server.bep

import com.intellij.openapi.diagnostic.logger
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.commons.BazelRelease
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceConfiguration
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceConfigurationId
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import java.nio.file.Path
import java.util.ArrayDeque

@ApiStatus.Internal
class BepOutput(
  internal val infoOutputGroupFileSets: Set<String> = emptySet(),
  internal val textProtoFileSets: Map<String, TextProtoDepSet> = emptyMap(),
  private val rootTargets: Set<WorkspaceTargetKey> = emptySet(),
  val options: List<String> = emptyList(),
  val configurations: Map<WorkspaceConfigurationId, WorkspaceConfiguration> = emptyMap(),
  var buildToolVersion: BazelRelease = BazelRelease.FALLBACK_VERSION,
) {
  /**
   * The `BINDIR` make variable of the first target configuration, relative to the execution root.
   * [BepServer] sets it after it creates the output.
   * In a build without targets, this is the configuration of the top-level targets, and `bazel info bazel-bin` gives the same directory.
   * A merge or a rename of the output does not keep it.
   */
  var targetBinDir: String? = null
    internal set

  fun rootTargets(): Set<WorkspaceTargetKey> = rootTargets

  fun filesByInfoOutputGroup(): Set<Path> {
    val rootIds = infoOutputGroupFileSets
    if (rootIds.isEmpty()) {
      return emptySet()
    }
    val result = HashSet<Path>(rootIds.size)
    val toVisit = ArrayDeque(rootIds)
    val visited = HashSet<String>(rootIds)
    while (!toVisit.isEmpty()) {
      val fileSetId = toVisit.remove()
      val fileSet = textProtoFileSets[fileSetId] ?: run {
        logger.error("Missing textproto for $fileSetId")
        continue
      }
      result.addAll(fileSet.files)
      for (child in fileSet.children) {
        if (visited.add(child)) {
          toVisit.add(child)
        }
      }
    }
    return result
  }

  /**
   * Rename all namedSetOfFiles occurring in the BepOutput by encoding the run number.
   */
  fun renameNamedSets(runNumber: Int): BepOutput {
    val renameSetName = { name: String -> "${runNumber}.${name}" }
    return BepOutput(
      infoOutputGroupFileSets = infoOutputGroupFileSets.map(renameSetName).toSet(),
      textProtoFileSets = textProtoFileSets.map { (key, entry) -> renameSetName(key) to TextProtoDepSet(entry.files, entry.children.map(renameSetName) ) }.toMap(),
      rootTargets = rootTargets,
      options = options,
      configurations = configurations,
      buildToolVersion = buildToolVersion,
    )
  }

  fun merge(anotherBepOutput: BepOutput): BepOutput = mergeAll(listOf(this, anotherBepOutput))

  companion object {
    private val logger = logger<BepOutput>()

    fun mergeAll(outputs: Iterable<BepOutput>): BepOutput = BepOutputBuilder().apply {
      outputs.forEach { add(it) }
    }.build()
  }
}
