package org.jetbrains.bazel.sync.workspace.snapshot

import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.label.Label
import org.jetbrains.bsp.protocol.BuildTarget
import org.jetbrains.bsp.protocol.id

@ApiStatus.Internal
interface ExecutableTargetsIndex {
  fun executableTargetsFor(label: Label): List<Label>

  companion object {
    val EMPTY: ExecutableTargetsIndex = object : ExecutableTargetsIndex {
      override fun executableTargetsFor(label: Label): List<Label> = listOf()
    }
  }
}

@ApiStatus.Internal
class InMemoryExecutableTargetsIndex internal constructor(
  private val hash2Keys: Map<Label, List<Label>>,
) : ExecutableTargetsIndex {
  override fun executableTargetsFor(label: Label): List<Label> = hash2Keys[label] ?: listOf()
}

@ApiStatus.Internal
object ExecutableTargetsIndexBuilder {
  fun build(targets: Collection<BuildTarget>): ExecutableTargetsIndex =
    InMemoryExecutableTargetsIndex(buildExecutableTargetsIndex(targets))

  internal fun buildExecutableTargetsIndex(targets: Collection<BuildTarget>): Map<Label, List<Label>> {
    val labelToTarget = targets.associateByTo(HashMap(targets.size)) { it.id }
    return ExecutableTargetsComputer.calculateExecutableTargets(targets = targets, labelToTargetInfo = labelToTarget)
      .mapKeys { (k, _) -> k as Label }
  }
}
