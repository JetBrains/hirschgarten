package org.jetbrains.bazel.protobuf.workspace

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.protobuf.lang.resolve.FileResolveProvider
import com.intellij.protobuf.lang.resolve.FileResolveProvider.ChildEntry
import com.intellij.psi.PsiElement
import com.intellij.psi.search.GlobalSearchScope
import org.jetbrains.bazel.config.isBazelProject

private const val DESCRIPTOR_IMPORT_PATH = "google/protobuf/descriptor.proto"

internal class BazelProtobufFileResolveProvider : FileResolveProvider {
  override fun findFile(path: String, project: Project): VirtualFile? =
    project.bazelProtoImportIndex.findFile(contextFile = null, importPath = path)

  override fun findFile(path: String, context: PsiElement): VirtualFile? =
    context.project.bazelProtoImportIndex.findFile(contextFile = context.contextFile(), importPath = path)

  override fun getChildEntries(path: String, project: Project): Collection<ChildEntry> =
    project.bazelProtoImportIndex.getChildEntries(contextFile = null, directory = path)

  override fun getChildEntries(path: String, context: PsiElement): Collection<ChildEntry> =
    context.project.bazelProtoImportIndex.getChildEntries(contextFile = context.contextFile(), directory = path)

  override fun getDescriptorFile(project: Project): VirtualFile? = findFile(DESCRIPTOR_IMPORT_PATH, project)

  override fun getSearchScope(project: Project): GlobalSearchScope = project.bazelProtoImportIndex.getSearchScope()

  // only overwrite other resolver results for bazel projects
  override fun isAuthoritative(project: Project): Boolean = project.isBazelProject

  override fun ownsContext(context: PsiElement): Boolean =
    context.contextFile()?.let { context.project.bazelProtoImportIndex.isOwned(it) } == true
}

private fun PsiElement.contextFile(): VirtualFile? = containingFile?.originalFile?.virtualFile
