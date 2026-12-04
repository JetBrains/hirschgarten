package org.jetbrains.bazel.protobuf.workspace

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VFileProperty
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.platform.backend.workspace.findEntitiesByVirtualFile
import com.intellij.platform.backend.workspace.impl.WorkspaceModelInternal
import com.intellij.platform.backend.workspace.virtualFile
import com.intellij.platform.backend.workspace.workspaceModel
import com.intellij.platform.workspace.storage.CachedValue
import com.intellij.platform.workspace.storage.EntityStorage
import com.intellij.platform.workspace.storage.entities
import com.intellij.platform.workspace.storage.url.VirtualFileUrl
import com.intellij.protobuf.lang.resolve.FileResolveProvider.ChildEntry
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.util.containers.ContainerUtil
import com.intellij.workspaceModel.ide.toPath
import org.jetbrains.bazel.sync.workspace.snapshot.TARGET_KEY_COMPARATOR
import org.jetbrains.bazel.utils.toRealPathOrSelf

@Service(Service.Level.PROJECT)
internal class BazelProtoImportIndex(private val project: Project) {
  private val importTrees = CachedValue { storage -> ImportTrees(project, storage) }

  fun findFile(contextFile: VirtualFile?, importPath: String): VirtualFile? =
    importTreesFor(contextFile).firstNotNullOfOrNull { it.findFile(importPath) }

  fun getChildEntries(contextFile: VirtualFile?, directory: String): Collection<ChildEntry> {
    val trimmed = directory.trim('/')
    return importTreesFor(contextFile)
      .flatMapTo(LinkedHashSet()) { it.children(trimmed) }
  }

  fun getSearchScope(): GlobalSearchScope = importTrees().scope

  fun isOwned(file: VirtualFile): Boolean = owningTargets(file).isNotEmpty()

  private fun importTreesFor(contextFile: VirtualFile?): List<ImportTree> {
    val trees = importTrees()
    val owners = contextFile?.let { owningTargets(it) }.orEmpty()
    return if (owners.isEmpty()) {
      listOf(trees.global)
    }
    else {
      owners.map { trees.forTarget(it) }
    }
  }

  private fun owningTargets(file: VirtualFile): List<BazelProtoTargetEntity> {
    val urlManager = project.workspaceModel.getVirtualFileUrlManager()
    val index = project.workspaceModel.currentSnapshot.getVirtualFileUrlIndex()
    val entities = index.findEntitiesByVirtualFile(file, urlManager)
      .ifEmpty {
        // file of a source entity is a real path, context file can have a path through a symlink
        file.canonicalFile?.takeIf { it != file }
          ?.let { index.findEntitiesByVirtualFile(it, urlManager) } ?: emptySequence()
      }
    return entities.filterIsInstance<BazelProtoSourceEntity>()
      .map { it.target }
      .distinctBy { it.symbolicId }
      .sortedWith(compareBy(TARGET_KEY_COMPARATOR) { it.targetKey })
      .toList()
  }

  private fun importTrees(): ImportTrees =
    (project.workspaceModel as WorkspaceModelInternal).entityStorage.cachedValue(importTrees)

  private class ImportTrees(private val project: Project, private val storage: EntityStorage) {
    private val treesByTarget = ContainerUtil.createConcurrentWeakValueMap<BazelProtoTargetId, ImportTree>()

    // all targets, a source file wins over a generated file, then the first target by label
    val global: ImportTree by lazy {
      val files = allSources().groupBy { it.importPath }
        .mapValues { (_, candidates) -> (candidates.firstOrNull { it.isSource } ?: candidates.first()).file }
      ImportTree(files)
    }

    val scope: GlobalSearchScope by lazy {
      val files = allSources().mapNotNull { it.file.toRealFile() }
      GlobalSearchScope.filesScope(project, files)
    }

    // transitive import closure of protobuf target
    fun forTarget(target: BazelProtoTargetEntity): ImportTree =
      treesByTarget.computeIfAbsent(target.symbolicId) { ImportTree(collect(target)) }

    private fun allSources() =
      storage.entities<BazelProtoTargetEntity>()
        .sortedWith(compareBy(TARGET_KEY_COMPARATOR) { it.targetKey })
        .flatMap { it.sources }
        .toList()

    // BFS, nearest target takes precedence
    private fun collect(root: BazelProtoTargetEntity): Map<String, VirtualFileUrl> {
      val result = HashMap<String, VirtualFileUrl>()
      val visited = hashSetOf(root.symbolicId)
      val queue = ArrayDeque(listOf(root))
      while (queue.isNotEmpty()) {
        val target = queue.removeFirst()
        for (source in target.sources) {
          result.putIfAbsent(source.importPath, source.file)
        }
        for (dependencyId in target.dependencies) {
          if (visited.add(dependencyId)) {
            storage.resolve(dependencyId)
              ?.let { queue.addLast(it) }
          }
        }
      }
      return result
    }
  }

  private class ImportTree(private val files: Map<String, VirtualFileUrl>) {
    private val children: Map<String, Set<ChildEntry>> by lazy {
      val children = HashMap<String, MutableSet<ChildEntry>>()
      for (importPath in files.keys) {
        val segments = importPath.split('/')
        for (index in segments.indices) {
          val directory = segments.subList(0, index).joinToString("/")
          val name = segments[index]
          val entry = if (index == segments.lastIndex) {
            ChildEntry.file(name)
          }
          else {
            ChildEntry.directory(name)
          }
          children.getOrPut(directory) { LinkedHashSet() } += entry
        }
      }
      children
    }

    fun findFile(importPath: String): VirtualFile? = files[importPath]?.toRealFile()

    fun children(directory: String): Set<ChildEntry> = children[directory].orEmpty()
  }
}

private fun VirtualFileUrl.toRealFile(): VirtualFile? {
  val file = virtualFile
  if (file != null && !file.`is`(VFileProperty.SYMLINK)) {
    return file
  }
  val realPath = toPath().toRealPathOrSelf()
  return VirtualFileManager.getInstance().findFileByNioPath(realPath) ?: file
}

internal val Project.bazelProtoImportIndex: BazelProtoImportIndex
  get() = service()
