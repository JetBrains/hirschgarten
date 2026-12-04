package org.jetbrains.bazel.protobuf.workspace

import com.intellij.openapi.util.NlsContexts
import com.intellij.platform.workspace.storage.EntitySource
import com.intellij.platform.workspace.storage.MutableEntityStorage
import com.intellij.platform.workspace.storage.impl.url.toVirtualFileUrl
import org.jetbrains.bazel.commons.getLocalRepositories
import org.jetbrains.bazel.protobuf.BazelProtobufBundle
import org.jetbrains.bazel.protobuf.target.ProtobufBuildTarget
import org.jetbrains.bazel.sync.workspace.importer.BazelWorkspaceImporter
import org.jetbrains.bazel.sync.workspace.importer.BazelWorkspaceImporterFactory
import org.jetbrains.bazel.sync.workspace.importer.WorkspaceImporterContext
import org.jetbrains.bazel.sync.workspace.importer.WorkspaceImporterPhase
import org.jetbrains.bazel.sync.workspace.importer.WorkspaceImporterResult
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceSnapshot
import org.jetbrains.bazel.sync.workspace.snapshot.filterBuildTarget
import org.jetbrains.bazel.workspacemodel.entities.WorkspaceModelTargetKey
import org.jetbrains.bsp.protocol.BuildTarget
import org.jetbrains.bsp.protocol.TaskId
import org.jetbrains.bsp.protocol.isGenerated
import org.jetbrains.bsp.protocol.isSource
import org.jetbrains.bsp.protocol.isUserCode

internal class BazelProtoWorkspaceImporter(private val context: WorkspaceImporterContext) : BazelWorkspaceImporter {
  class Factory : BazelWorkspaceImporterFactory {
    override fun createWorkspaceImporter(context: WorkspaceImporterContext): BazelWorkspaceImporter =
      BazelProtoWorkspaceImporter(context)
  }

  private var protoTargets: List<Pair<BuildTarget, ProtobufBuildTarget>> = emptyList()

  override val importerName: @NlsContexts.ProgressTitle String
    get() = BazelProtobufBundle.message("console.task.model.proto.importer")

  override suspend fun import(phase: WorkspaceImporterPhase, snapshot: WorkspaceSnapshot, taskId: TaskId): WorkspaceImporterResult {
    when (phase) {
      is WorkspaceImporterPhase.Initialize -> {
        protoTargets = snapshot.targets.allTargets()
          .filterBuildTarget<ProtobufBuildTarget>()
          .toList()
      }

      is WorkspaceImporterPhase.WorkspaceApply -> {
        addWorkspaceEntities(phase.builder, phase.entitySource, snapshot)
      }

      WorkspaceImporterPhase.Finalize -> {}
      WorkspaceImporterPhase.PostProcessing -> {}
    }
    return WorkspaceImporterResult.Success
  }

  private fun addWorkspaceEntities(builder: MutableEntityStorage, entitySource: EntitySource, snapshot: WorkspaceSnapshot) {
    val localRepositories = snapshot.repoMapping.getLocalRepositories()
    for ((target, protoTarget) in protoTargets) {
      builder addEntity BazelProtoTargetEntity(
        _targetKey = WorkspaceModelTargetKey.of(target.key),
        dependencies = target.dependencies.map { BazelProtoTargetId(WorkspaceModelTargetKey.of(it.targetKey)) }.distinct(),
        entitySource = entitySource,
      ) {
        sources = protoTarget.sources.mapNotNull { (importPath, location) ->
          val path = context.outputResolver.resolve(location, localRepositories)
                     ?: return@mapNotNull null
          BazelProtoSourceEntity(
            importPath = importPath,
            file = path.toVirtualFileUrl(context.vfuManager),
            isSource = location.isSource,
            isExternal = location.isGenerated || !location.isUserCode(snapshot.repoMapping),
            entitySource = entitySource,
          )
        }
      }
    }
  }
}
