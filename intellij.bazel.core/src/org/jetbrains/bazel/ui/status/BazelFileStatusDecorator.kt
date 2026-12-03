package org.jetbrains.bazel.ui.status

import com.intellij.ide.projectView.PresentationData
import com.intellij.ide.projectView.ProjectView
import com.intellij.ide.projectView.ProjectViewNode
import com.intellij.ide.projectView.ProjectViewNodeDecorator
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.extensions.ExtensionPointName
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.impl.EditorTabColorProvider
import com.intellij.openapi.fileEditor.impl.EditorTabTitleProvider
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.NlsContexts
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.toNioPathOrNull
import com.intellij.ui.EditorNotificationPanel
import com.intellij.ui.EditorNotificationProvider
import com.intellij.ui.EditorNotifications
import com.intellij.ui.JBColor
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.treeStructure.ProjectViewUpdateCause
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.annotations.Nls
import org.jetbrains.bazel.action.registered.openProjectView
import org.jetbrains.bazel.commons.LanguageClass
import org.jetbrains.bazel.config.BazelFeatureFlags
import org.jetbrains.bazel.config.BazelPluginBundle
import org.jetbrains.bazel.config.isBazelProject
import org.jetbrains.bazel.config.rootDir
import org.jetbrains.bazel.coroutines.BazelCoroutineService
import org.jetbrains.bazel.ignore.BazelIgnoreService
import org.jetbrains.bazel.sync.status.SyncStatusListener
import org.jetbrains.bazel.sync.status.isSyncInProgress
import org.jetbrains.bazel.sync.ProjectSyncScope
import org.jetbrains.bazel.sync.ProjectSyncService
import org.jetbrains.bazel.target.targetStorage
import org.jetbrains.bazel.workspace.fileEvents.BazelFileEventProcessor
import org.jetbrains.jps.model.java.JavaResourceRootType
import java.awt.Color
import java.util.function.Function
import javax.swing.JComponent

/** Gives the value of one presentation of an unsynced source file. A null value hides the presentation. */
@ApiStatus.Internal
fun interface FileStatusModifier<T> {
  fun apply(project: Project, file: VirtualFile): T
}

/** The project tree presentation of an unsynced source file. The core writes it into the [PresentationData] of the node. */
@ApiStatus.Internal
data class UnsyncedNodePresentation(val hint: @Nls String, val background: Color?)

/**
 * Finds and shows an unsynced source file in a Bazel project.
 *
 * The core uses the first extension whose [isApplicable] returns true. Without one, the core uses the Bazel behavior.
 * The core checks the common conditions before it calls [isUnsynced] and then asks for a presentation only for a unsynced files.
 * A null modifier keeps the Bazel presentation at that place. A modifier that returns null hides the place.
 */
@ApiStatus.Internal
interface BazelFileStatusDecorator {
  fun isApplicable(project: Project, file: VirtualFile): Boolean

  /** Returns true if no synced target contains [file]. [isNotInSyncedTarget] is the Bazel check. */
  fun isUnsynced(project: Project, file: VirtualFile): Boolean

  val editorTabColor: FileStatusModifier<Color?>?
    get() = null

  val editorTabTitle: FileStatusModifier<@NlsContexts.TabTitle String?>?
    get() = null

  val projectViewNode: FileStatusModifier<UnsyncedNodePresentation?>?
    get() = null

  val editorNotification: FileStatusModifier<Function<in FileEditor, out JComponent?>?>?
    get() = null

  /**
   * The core calls this function of every extension on the EDT when the status of the files can change.
   * Refresh each place outside the core that shows the status, e.g. the CLion project status banner.
   */
  fun refreshPresentation(project: Project) {}

  companion object {
    val EP_NAME: ExtensionPointName<BazelFileStatusDecorator> = ExtensionPointName("org.jetbrains.bazel.fileStatusDecorator")
  }
}

internal class BazelSourceFileEditorTabColorProvider : EditorTabColorProvider {
  override fun getEditorTabColor(project: Project, file: VirtualFile): Color? {
    if (!project.isBazelProject) return null
    if (!BazelFeatureFlags.highlightUnsyncedSourceFiles) return null
    return findUnsyncedFile(project, file)?.presentation({ it.editorTabColor }) { UNSYNCED_BACKGROUND_COLOR }
  }
}

internal class BazelSourceFileEditorTabTitleProvider : EditorTabTitleProvider {
  private fun getEditorTabTitleImpl(project: Project, file: VirtualFile): String? {
    return findUnsyncedFile(project, file)?.presentation({ it.editorTabTitle }) {
      "${file.presentableName} ${BazelPluginBundle.message("sync.status.unsynced.source.file.hint")}"
    }
  }

  override suspend fun getEditorTabTitleAsync(project: Project, file: VirtualFile): String? {
    if (!project.isBazelProject) return null
    if (!BazelFeatureFlags.highlightUnsyncedSourceFiles) return null
    return readAction {
      getEditorTabTitleImpl(project, file)
    }
  }

  override fun getEditorTabTitle(project: Project, file: VirtualFile): String? {
    if (!project.isBazelProject) return null
    if (!BazelFeatureFlags.highlightUnsyncedSourceFiles) return null
    return ReadAction.computeCancellable<String, RuntimeException> {
      getEditorTabTitleImpl(project, file)
    }
  }
}

internal class BazelSourceFileNotificationProvider : EditorNotificationProvider {
  override fun collectNotificationData(project: Project, file: VirtualFile): Function<in FileEditor, out JComponent?>? {
    if (!project.isBazelProject) return null
    if (!BazelFeatureFlags.highlightUnsyncedSourceFiles) return null
    return findUnsyncedFile(project, file)?.presentation({ it.editorNotification }) {
      Function { UnsyncedSourceFileEditorPanel(project, it) }
    }
  }

  private class UnsyncedSourceFileEditorPanel(project: Project, fileEditor: FileEditor) :
    EditorNotificationPanel(fileEditor, Status.Warning) {
    init {
      text = BazelPluginBundle.message("sync.status.unsynced.source.file.notification")
      createActionLabel(
        BazelPluginBundle.message("widget.config.file.popup.message", BazelPluginBundle.message("tool.window.generic.config.file")),
      ) {
        BazelCoroutineService.getInstance(project).start {
          openProjectView(project)
        }
      }
      createActionLabel(resyncSourceFileText(fileEditor.file)) {
        resyncSourceFile(project, fileEditor.file)
      }
    }
  }
}

/** Syncs one source file. Without a local path for the file, it syncs the full project. */
@ApiStatus.Internal
class ResyncSourceFileAction(private val file: VirtualFile) : AnAction(resyncSourceFileText(file)), DumbAware {
  override fun actionPerformed(e: AnActionEvent) {
    val project = e.project ?: return
    resyncSourceFile(project, file)
  }
}

private fun resyncSourceFileText(file: VirtualFile): @Nls String =
  if (file.toNioPathOrNull() != null) BazelPluginBundle.message("sync.status.unsynced.source.file.banner.resync.file")
  else BazelPluginBundle.message("resync.action.text")

private fun resyncSourceFile(project: Project, file: VirtualFile) {
  val localFile = file.toNioPathOrNull()
  val scope =
    if (localFile != null) ProjectSyncScope.Files(files = listOf(localFile), build = false)
    else ProjectSyncScope.Full(build = false, phased = false)
  BazelCoroutineService.getInstance(project).start {
    project.service<ProjectSyncService>().sync(scope)
  }
}

private val IGNORE_COLOR: JBColor = JBColor(Color(159, 107, 0), Color(159, 107, 0))
private val UNSYNCED_BACKGROUND_COLOR: JBColor = JBColor(Color(252, 234, 234), Color(94, 56, 56))

internal class BazelSourceFileNodeDecorator(private val project: Project) : ProjectViewNodeDecorator {
  override fun decorate(node: ProjectViewNode<*>, data: PresentationData) {
    if (!project.isBazelProject) return
    val vFile = node.virtualFile ?: return
    if (BazelFeatureFlags.highlightIgnoredSourceFiles && showAsIgnoredSourceFile(project, vFile)) {
      data.forcedTextForeground = IGNORE_COLOR
      return
    }
    if (!BazelFeatureFlags.highlightUnsyncedSourceFiles) return
    val presentation = findUnsyncedFile(project, vFile)?.presentation({ it.projectViewNode }) {
      UnsyncedNodePresentation(BazelPluginBundle.message("sync.status.unsynced.source.file.hint"), UNSYNCED_BACKGROUND_COLOR)
    } ?: return
    data.addText(vFile.name + " ", SimpleTextAttributes.REGULAR_ATTRIBUTES)
    data.addText(presentation.hint, SimpleTextAttributes.GRAYED_ITALIC_ATTRIBUTES)
    data.background = presentation.background
  }
}

/** An unsynced source file and the extension that handles it. Without an applicable extension, [decorator] is null. */
private class UnsyncedFile(
  private val project: Project,
  private val file: VirtualFile,
  private val decorator: BazelFileStatusDecorator?,
) {
  /** Returns the value of the [modifier] of [decorator]. Without a modifier, it returns the Bazel value [default]. */
  fun <T> presentation(modifier: (BazelFileStatusDecorator) -> FileStatusModifier<T>?, default: () -> T): T {
    // Do not use `?:` here. A modifier can return null to hide the presentation.
    val selected = decorator?.let(modifier)
    return if (selected != null) selected.apply(project, file) else default()
  }
}

private fun findUnsyncedFile(project: Project, file: VirtualFile): UnsyncedFile? {
  if (!canBeUnsynced(project, file)) return null
  val decorator = BazelFileStatusDecorator.EP_NAME.extensionList.firstOrNull { it.isApplicable(project, file) }
  val isUnsynced = decorator?.isUnsynced(project, file) ?: isNotInSyncedTarget(project, file)
  return if (isUnsynced) UnsyncedFile(project, file, decorator) else null
}

/** The conditions that every [BazelFileStatusDecorator] shares. */
private fun canBeUnsynced(project: Project, file: VirtualFile): Boolean {
  if (file.isDirectory) return false
  val extension = file.extension ?: return false
  if (LanguageClass.fromExtension(extension) == null) return false
  try {
    if (!file.toNioPath().startsWith(project.rootDir.toNioPath())) return false
  }
  catch (_: UnsupportedOperationException) {
    return false
  }

  if (project.isSyncInProgress()) return false
  if (!BazelFileEventProcessor.getInstance(project).isIdle()) return false
  if (BazelIgnoreService.getInstance(project).isIgnored(file)) return false
  if (ProjectFileIndex.getInstance(project).isExcluded(file)) return false
  if (!project.targetStorage.isSynced()) return false
  return true
}

/** Returns true if no synced target contains [file]. Files in a resource root are never unsynced. */
@ApiStatus.Internal
fun isNotInSyncedTarget(project: Project, file: VirtualFile): Boolean {
  val isResource = ProjectFileIndex
    .getInstance(project)
    .isUnderSourceRootOfType(file, setOf(JavaResourceRootType.RESOURCE, JavaResourceRootType.TEST_RESOURCE))

  if (isResource) return false
  return project.targetStorage.getTargetsForFile(file).isEmpty()
}

@ApiStatus.Internal
fun showAsUnsyncedSourceFile(project: Project, file: VirtualFile): Boolean = findUnsyncedFile(project, file) != null

@ApiStatus.Internal
fun showAsIgnoredSourceFile(project: Project, file: VirtualFile): Boolean {
  if (project.isSyncInProgress()) return false
  return BazelIgnoreService.getInstance(project).isIgnored(file)
}

@Service(Service.Level.PROJECT)
@ApiStatus.Internal
class BazelFileStatusRefresher(private val project: Project, coroutineScope: CoroutineScope) {
  init {
    coroutineScope.launch {
      project.targetStorage.views.collect {
        refreshAllFilesPresentation()
      }
    }

    project.messageBus.connect().subscribe(
      SyncStatusListener.TOPIC,
      object : SyncStatusListener {
        override fun syncStarted() {
          // Cleanup all "unsynced" presentations early
          refreshAllFilesPresentation()
        }

        override fun syncFinished(canceled: Boolean) {
          refreshAllFilesPresentation()
        }
      },
    )
  }

  fun refreshAllFilesPresentation() {
    BazelCoroutineService.getInstance(project).start {
      withContext(Dispatchers.EDT) {
        ProjectView.getInstance(project).refresh(ProjectViewUpdateCause.PLUGIN_BAZEL)
        EditorNotifications.getInstance(project).updateAllNotifications()
        with(FileEditorManager.getInstance(project)) {
          openFiles.forEach {
            updateFilePresentation(it)
          }
        }
        BazelFileStatusDecorator.EP_NAME.forEachExtensionSafe { it.refreshPresentation(project) }
      }
    }
  }

  companion object {
    fun getInstance(project: Project): BazelFileStatusRefresher = project.service()
  }
}
