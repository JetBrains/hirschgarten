package org.jetbrains.bazel.assertions

import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.bazel.clion.sync.CcToolchainBuildTarget
import org.jetbrains.bazel.clion.workspace.CcCompilerInfo
import org.jetbrains.bazel.clion.workspace.CcTargetUtils
import org.jetbrains.bazel.clion.workspace.mapXcodeIdeInfo
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.sync.workspace.DefaultOutputLocationResolver
import org.jetbrains.bazel.sync.workspace.persistence.WorkspaceSnapshotService
import org.jetbrains.bsp.protocol.BuildTarget

suspend fun Project.findTargets(label: Label): List<BuildTarget> {
  val snapshot = service<WorkspaceSnapshotService>().currentSnapshot()

  return snapshot.targetGraph.allTargets
    .filter { it.label == label }
    .mapNotNull { snapshot.targets.findTargetByKey(it) }
    .toList()
}

suspend fun Project.findTarget(label: Label): BuildTarget {
  val targets = findTargets(label)
  assertThat(targets).hasSize(1)

  return targets.single()
}

suspend fun Project.findTargets(label: String): List<BuildTarget> {
  return findTargets(Label.parse(label))
}

suspend fun Project.findTarget(label: String): BuildTarget {
  val targets = findTargets(label)
  assertThat(targets).hasSize(1)

  return targets.single()
}

suspend fun Project.findToolchain(target: BuildTarget): BuildTarget? {
  val snapshot = service<WorkspaceSnapshotService>().currentSnapshot()
  return CcTargetUtils.findToolchain(snapshot, target)
}

suspend fun Project.findCompiler(target: BuildTarget): CcCompilerInfo? {
  val snapshot = service<WorkspaceSnapshotService>().currentSnapshot()
  return CcTargetUtils.findCompiler(this, snapshot, target)
}

suspend fun Project.mapXcodeInfo(toolchain: CcToolchainBuildTarget): CcToolchainBuildTarget.XcodeInfo? {
  val snapshot = service<WorkspaceSnapshotService>().currentSnapshot()
  val resolver = DefaultOutputLocationResolver.createExecrootResolving(snapshot.bazelInfo)
  return mapXcodeIdeInfo(toolchain, resolver)
}
