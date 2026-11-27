package org.jetbrains.bazel.test.framework.testproject

import org.jetbrains.bazel.commons.BazelInfo
import org.jetbrains.bazel.commons.RepoMappingDisabled
import org.jetbrains.bazel.sync.workspace.snapshot.File2TargetMapBuilder
import org.jetbrains.bazel.sync.workspace.snapshot.FileToTargetMap
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import java.nio.file.Path

fun testFileToTargetMap(
  targets: Map<Path, List<WorkspaceTargetKey>> = emptyMap(),
  bazelInfo: BazelInfo = testProjectBazelInfo(workspaceRoot = Path.of("/workspace")),
): FileToTargetMap {
  val map = File2TargetMapBuilder(bazelInfo, RepoMappingDisabled).build(emptyList())
  for ((file, keys) in targets) {
    map.addMapping(file, keys)
  }
  return map
}
