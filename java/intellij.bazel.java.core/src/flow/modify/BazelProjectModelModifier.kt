package org.jetbrains.bazel.flow.modify

import com.intellij.java.library.getMavenCoordinates
import com.intellij.openapi.application.readAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.DependencyScope
import com.intellij.openapi.roots.ExternalLibraryDescriptor
import com.intellij.openapi.roots.JavaProjectModelModifier
import com.intellij.openapi.roots.impl.IdeaProjectModelModifier
import com.intellij.openapi.roots.libraries.Library
import com.intellij.openapi.roots.libraries.LibraryTablesRegistrar
import com.intellij.platform.backend.workspace.WorkspaceModel
import com.intellij.platform.backend.workspace.workspaceModel
import com.intellij.platform.workspace.jps.entities.modifyModuleEntity
import com.intellij.pom.java.LanguageLevel
import com.intellij.workspaceModel.ide.legacyBridge.findLibraryEntity
import com.intellij.workspaceModel.ide.legacyBridge.findModuleEntity
import kotlinx.coroutines.CoroutineScope
import org.jetbrains.bazel.config.BazelPluginBundle
import org.jetbrains.bazel.config.isBazelProject
import org.jetbrains.bazel.coroutines.BazelCoroutineService
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.label.ResolvedLabel
import org.jetbrains.bazel.label.assumeResolved
import org.jetbrains.bazel.languages.starlark.formatting.formatBuildFile
import org.jetbrains.bazel.languages.starlark.psi.StarlarkArgumentList
import org.jetbrains.bazel.languages.starlark.psi.StarlarkKeywordArgumentExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkListLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.addLastArgument
import org.jetbrains.bazel.languages.starlark.psi.ext.bazel.findRuleTarget
import org.jetbrains.bazel.languages.starlark.psi.ext.insertString
import org.jetbrains.bazel.languages.starlark.psi.ext.keywordArgument
import org.jetbrains.bazel.languages.starlark.references.findBuildFile
import org.jetbrains.bazel.languages.starlark.rename.StarlarkElementGenerator
import org.jetbrains.bazel.languages.starlark.repomapping.toShortString
import org.jetbrains.bazel.ui.notifications.BazelBalloonNotifier
import org.jetbrains.bazel.ui.widgets.jumpToBuildFile
import org.jetbrains.bazel.workspacemodel.entities.BazelModuleExtensionEntity
import org.jetbrains.bazel.workspacemodel.entities.WorkspaceModelTargetLabelList
import org.jetbrains.bazel.workspacemodel.entities.bazelLibraryExtension
import org.jetbrains.bazel.workspacemodel.entities.bazelModuleExtension
import org.jetbrains.bazel.workspacemodel.entities.targetKey
import org.jetbrains.bsp.protocol.StrictDependencyCheckedType
import org.jetbrains.concurrency.AsyncPromise
import org.jetbrains.concurrency.Promise
import org.jetbrains.concurrency.await

private val log = logger<BazelProjectModelModifier>()

internal class BazelProjectModelModifier(private val project: Project) : JavaProjectModelModifier() {
  private val ideaProjectModelModifier = IdeaProjectModelModifier(project)

  override fun addModuleDependency(
    from: Module,
    to: Module,
    scope: DependencyScope,
    exported: Boolean,
  ): Promise<Void>? =
    asyncPromise {
      val labelToInsert = to.findModuleEntity()
        ?.bazelModuleExtension
        ?.targetKey?.label
      if (tryAddingModuleDependencyToBuildFile(from, labelToInsert)) {
        // We used to do a partial resync here, but simply modifying the project model is quicker
        addToStrictDependenciesList(from, labelToInsert)
        ideaProjectModelModifier.addModuleDependency(from, to, scope, true)?.await()
      }
      else {
        from.jumpToBuildFile()
        notifyAutomaticDependencyAdditionFailure()
      }
    }

  override fun addLibraryDependency(
    from: Module,
    library: Library,
    scope: DependencyScope,
    exported: Boolean,
  ): Promise<Void>? =
    asyncPromise {
      val labelToInsert = library.findLibraryEntity(from.project.workspaceModel.currentSnapshot)
        ?.bazelLibraryExtension
        ?.takeIf { !it.isSynthetic }
        ?.targetKey?.label
      if (tryAddingModuleDependencyToBuildFile(from, labelToInsert)) {
        addToStrictDependenciesList(from, labelToInsert)
        // We should actually depend on the library module, not the library itself
        val libraryModuleName = checkNotNull(library.name)
        val libraryModule = ModuleManager.getInstance(project).findModuleByName(libraryModuleName)
        if (libraryModule != null) {
          ideaProjectModelModifier.addModuleDependency(from, libraryModule, scope, true)?.await()
          return@asyncPromise
        }
        else {
          log.warn("Can't find library module $libraryModuleName")
        }
        ideaProjectModelModifier.addLibraryDependency(from, library, scope, true)?.await()
      }
      else {
        from.jumpToBuildFile()
        notifyAutomaticDependencyAdditionFailure()
      }
    }

  private suspend fun tryAddingModuleDependencyToBuildFile(from: Module, labelToInsert: Label?): Boolean {
    if (labelToInsert !is ResolvedLabel) return false
    val targetRuleLabel: ResolvedLabel = from.findModuleEntity()?.bazelModuleExtension?.targetKey?.label?.assumeResolved()
                                         ?: return false
    val targetBuildFile = readAction { findBuildFile(from.project, targetRuleLabel) } ?: return false
    val ruleTarget = readAction { targetBuildFile.findRuleTarget(targetRuleLabel.targetName) } ?: return false
    val argList = readAction { ruleTarget.argumentList }
    val depsArg = readAction { argList.depsArgument } ?: run {
      WriteCommandAction.runWriteCommandAction(from.project) {
        val node = StarlarkElementGenerator(this.project).createKeywordArgument("deps = [],")
        argList.addLastArgument(node.psi)
      }
      readAction { argList.depsArgument }
    }
    val depsList = readAction { depsArg?.expression as? StarlarkListLiteralExpression }

    var insertSuccessful = false

    try {
      WriteCommandAction.runWriteCommandAction(from.project) {
        depsList?.insertString(labelToInsert.toShortString(project))
        insertSuccessful = true
      }
    }
    catch (e: Exception) {
      log.warn("Failed to insert target $labelToInsert as a dependency for target $targetRuleLabel", e)
    }
    if (insertSuccessful) {
      BazelCoroutineService.getInstance(from.project).start {
        formatBuildFile(targetBuildFile)
      }
    }
    return insertSuccessful
  }

  private suspend fun addToStrictDependenciesList(from: Module, labelToInsert: Label?) {
    if (labelToInsert == null)
      return

    val moduleEntity = from.findModuleEntity()
    val bazelModuleExt = moduleEntity?.bazelModuleExtension ?: return
    if (bazelModuleExt.strictDependencies.check == StrictDependencyCheckedType.OFF) return // Module does not use strict deps

    WorkspaceModel.getInstance(project).update("Add $labelToInsert to strict dependencies list") { builder ->
      builder.modifyModuleEntity(moduleEntity) {
        this.bazelModuleExtension = BazelModuleExtensionEntity(
          _targetKey = bazelModuleExt._targetKey,
          rootTypeId = bazelModuleExt.rootTypeId,
          strictDependencies = WorkspaceModelTargetLabelList(
            bazelModuleExt.strictDependencies.check,
            bazelModuleExt.strictDependencies.labels + labelToInsert.toString(),
          ),
          entitySource = bazelModuleExt.entitySource,
        )
      }
    }
  }

  private fun notifyAutomaticDependencyAdditionFailure() {
    BazelBalloonNotifier.warn(
      BazelPluginBundle.message("balloon.add.target.dependency.to.build.file.failed.title"),
      BazelPluginBundle.message("balloon.add.target.dependency.to.build.file.failed.message"),
    )
  }

  override fun addExternalLibraryDependency(
    modules: Collection<Module>,
    descriptor: ExternalLibraryDescriptor,
    scope: DependencyScope,
  ): Promise<Void>? =
    asyncPromise {
      if (modules.size != 1) {
        modules.firstOrNull()?.jumpToBuildFile()
        notifyAutomaticDependencyAdditionFailure()
        return@asyncPromise
      }

      val libraryToAdd =
        LibraryTablesRegistrar.getInstance().getLibraryTable(project).libraries.firstOrNull {
          val mavenCoordinates = it.getMavenCoordinates() ?: return@firstOrNull false
          mavenCoordinates.groupId == descriptor.libraryGroupId && mavenCoordinates.artifactId == descriptor.libraryArtifactId
        }
      if (libraryToAdd != null) {
        addLibraryDependency(modules.single(), libraryToAdd, scope, true)?.await()
        return@asyncPromise
      }

      modules.firstOrNull()?.jumpToBuildFile()
      notifyAutomaticDependencyAdditionFailure()
    }

  override fun changeLanguageLevel(module: Module, level: LanguageLevel): Promise<Void>? =
    asyncPromise {
      module.jumpToBuildFile()
    }

  private suspend fun Module.jumpToBuildFile() {
    val target = findModuleEntity()?.bazelModuleExtension?.targetKey?.label ?: return
    jumpToBuildFile(project, target)
  }

  private fun asyncPromise(callable: suspend CoroutineScope.() -> Unit): Promise<Void>? {
    if (!project.isBazelProject) return null
    return AsyncPromise<Void>().also { promise ->
      BazelCoroutineService.getInstance(project).startAsync(callable = callable).invokeOnCompletion { throwable ->
        if (throwable != null) {
          promise.setError(throwable)
        }
        else {
          promise.setResult(null)
        }
      }
    }
  }
}

/** The `deps` argument. Some custom macros name it `dependencies`. */
private val StarlarkArgumentList.depsArgument: StarlarkKeywordArgumentExpression?
  get() = keywordArgument("deps") ?: keywordArgument("dependencies")
