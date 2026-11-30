package org.jetbrains.bazel.sync.workspace.persistence.mvstore

import com.intellij.openapi.diagnostic.Logger
import org.h2.mvstore.MVStore
import java.nio.file.Path
import kotlin.io.path.createParentDirectories

internal fun openMvStore(log: Logger, file: Path): MVStore {
  file.createParentDirectories()
  val store = MVStore.Builder()
    .fileName(file.toAbsolutePath().toString())
    .backgroundExceptionHandler { _, e -> log.warn("Background error in snapshot storage", e) }
    .autoCommitDisabled()
    .cacheSize(16)
    .open()
  store.versionsToKeep = 0
  return store
}
