package org.jetbrains.bazel.sync.workspace.persistence.mvstore

import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.sync.workspace.snapshot.ExecutableTargetsIndex

internal class PersistentExecutableTargetsIndex(val source: SnapshotSource) : ExecutableTargetsIndex {
  override fun executableTargetsFor(label: Label): List<Label> = source.reader.findExecutableTargets(source.partial, label)
}
