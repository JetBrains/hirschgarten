package org.jetbrains.bazel.protobuf.target

import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bsp.protocol.BuildTargetData
import org.jetbrains.bsp.protocol.OutputLocation

@ApiStatus.Internal
data class ProtobufBuildTarget(
  // import path -> srcs file, not copy or symlink under _virtual_imports
  val sources: Map<String, OutputLocation>,
) : BuildTargetData
