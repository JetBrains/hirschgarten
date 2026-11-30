package org.jetbrains.bazel.run.debugInfo

import org.jetbrains.annotations.ApiStatus

@ApiStatus.Internal
enum class DebugInfoChoice {
  OPEN_PROJECT_VIEW,
  USE_DBG,
  DEBUG_ANYWAY,
  ALWAYS_DEBUG,
  CANCEL,
}
