package org.jetbrains.bazel.languages.starlark.types

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.commons.BazelRelease
import org.jetbrains.bazel.commons.StarlarkTypeSemantics
import org.jetbrains.bazel.label.Apparent
import org.jetbrains.bazel.label.Canonical
import org.jetbrains.bazel.label.Main
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.references.findBuildFilePathFor
import org.jetbrains.bazel.languages.starlark.repomapping.calculateLabel
import org.jetbrains.bazel.languages.starlark.repomapping.findContainingBazelRepo
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceSnapshot
import org.jetbrains.bazel.sync.workspace.snapshot.hasCommonSyncConfig
import org.jetbrains.bazel.sync.workspace.snapshot.safeWorkspaceSnapshotOrNull

@ApiStatus.Internal
sealed interface StarlarkTypeSyntaxSupportStatus {
  data object Enabled : StarlarkTypeSyntaxSupportStatus

  data object NotBzlFile : StarlarkTypeSyntaxSupportStatus

  data class UnsupportedRelease(val release: BazelRelease) : StarlarkTypeSyntaxSupportStatus

  data object SyntaxFlagOff : StarlarkTypeSyntaxSupportStatus

  data object PathNotAllowed : StarlarkTypeSyntaxSupportStatus

  companion object {

    fun of(file: VirtualFile, project: Project): StarlarkTypeSyntaxSupportStatus {
      if (file.extension != "bzl") return NotBzlFile
      val snapshot = project.safeWorkspaceSnapshotOrNull?.takeIf { it.hasCommonSyncConfig }
      val semantics = starlarkTypeSemantics(snapshot)
      val release = snapshot?.bazelInfo?.release
      return when {
        semantics.isTypeSyntaxAllowed(project, file) -> Enabled
        semantics.isTypeSyntaxEnabled -> PathNotAllowed
        StarlarkTypeSemantics.isDisabled(release) -> UnsupportedRelease(release)
        else -> SyntaxFlagOff
      }
    }
  }
}

@ApiStatus.Internal
fun PsiFile.isStarlarkTypeSyntaxEnabled(project: Project): Boolean {
  if (this !is StarlarkFile) return false
  val virtualFile = originalFile.viewProvider.virtualFile
  if (virtualFile.isDirectory) return false
  return starlarkTypeSemantics(snapshot = project.safeWorkspaceSnapshotOrNull)
    .isTypeSyntaxAllowed(project, virtualFile)
}

@ApiStatus.Internal
fun Project.isStarlarkTypeCheckingEnabled(): Boolean {
  val semantics = starlarkTypeSemantics(snapshot = safeWorkspaceSnapshotOrNull)
  return semantics.isStaticTypeCheckingEnabled || semantics.isDynamicTypeCheckingEnabled
}

/** With type checking, Bazel 10 gives a type alias a value. Bazel 9 only reserves the name of the alias. */
@ApiStatus.Internal
fun Project.isStarlarkTypeAliasValue(): Boolean {
  val snapshot = safeWorkspaceSnapshotOrNull?.takeIf { it.hasCommonSyncConfig } ?: return false
  return snapshot.bazelInfo.release.major >= 10 && isStarlarkTypeCheckingEnabled()
}

private fun StarlarkTypeSemantics.isTypeSyntaxAllowed(project: Project, file: VirtualFile): Boolean {
  if (!isTypeSyntaxEnabled || file.extension != "bzl") return false
  if (typesAllowedPaths.isEmpty()) return true
  val label = canonicalLabel(project, file) ?: return false
  return typesAllowedPaths.any { label.startsWith(it) }
}

private fun starlarkTypeSemantics(snapshot: WorkspaceSnapshot?): StarlarkTypeSemantics = when {
  snapshot != null && snapshot.hasCommonSyncConfig -> snapshot.bazelInfo.starlarkTypes
  else -> StarlarkTypeSemantics.default(null)
}

private fun canonicalLabel(project: Project, file: VirtualFile): String? {
  val repoRoot = findContainingBazelRepo(file) ?: return null
  val buildFile = findBuildFilePathFor(file, repoRoot) ?: return null
  val targetName = VfsUtilCore.getRelativePath(file, buildFile.parent) ?: return null
  val label = calculateLabel(project, buildFile, targetName) ?: return null
  return when (label.repo) {
    Main -> label.toString().removePrefix(Main.toString())
    is Canonical, is Apparent -> label.toString()
  }
}
