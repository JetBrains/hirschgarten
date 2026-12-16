package org.jetbrains.bazel.server.bzlmod

import com.intellij.openapi.project.Project
import kotlinx.coroutines.CancellationException
import org.jetbrains.bazel.bazelrunner.BazelRunner
import org.jetbrains.bazel.bazelrunner.ModuleResolver
import org.jetbrains.bazel.bazelrunner.ShowRepoResult
import org.jetbrains.bazel.commons.BazelInfo
import org.jetbrains.bazel.commons.BzlmodRepoMapping
import org.jetbrains.bazel.commons.RepoMapping
import org.jetbrains.bazel.commons.RepoMappingDisabled
import org.jetbrains.bazel.config.BazelBackendBundle
import org.jetbrains.bazel.label.Canonical
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.label.ResolvedLabel
import org.jetbrains.bazel.languages.projectview.ProjectView
import org.jetbrains.bazel.languages.starlark.repomapping.externalRepositoriesTreatedAsInternal
import org.jetbrains.bazel.progress.syncConsole
import org.jetbrains.bazel.progress.withSubtask
import org.jetbrains.bazel.server.BazelServerFacade
import org.jetbrains.bsp.protocol.BazelTaskLogger
import org.jetbrains.bsp.protocol.TaskId
import java.nio.file.Path
import kotlin.io.path.Path

/**
 * Bazel internal repository name, bazel describe it as `local_repository` but we have to treat is as external.
 */
private const val BAZEL_TOOLS_REPO_NAME = "bazel_tools"

internal val rootRulesToNeededTransitiveRules = mapOf(
  "rules_kotlin" to listOf("rules_java"),
  "rules_scala" to listOf("rules_java"),
)

internal suspend fun calculateRepoNameMappingOnly(
  projectView: ProjectView,
  bazelRunner: BazelRunner,
  bazelInfo: BazelInfo,
  taskLogger: BazelTaskLogger,
  taskId: TaskId,
): RepoMapping {
  if (!bazelInfo.isBzlModEnabled) {
    return RepoMappingDisabled
  }
  val moduleResolver = ModuleResolver(bazelRunner, projectView, taskId)
  val moduleApparentNameToCanonicalName =
    try {
      // empty string is the name of the root module
      moduleResolver.getRepoMappings(listOf("")).get("").orEmpty()
    }
    catch (e: CancellationException) {
      throw e
    }
    catch (e: Exception) {
      taskLogger.error(e.toString())
      return RepoMappingDisabled
    }

  fun coveredByMap(
    repositoryNames: List<String>,
    mapping: Map<String, String>,
  ) = repositoryNames.all { mapping.containsKey(it) }

  val bcrNameOfReposWithTransitiveNeeds = rootRulesToNeededTransitiveRules.filter {
    !coveredByMap(it.value, moduleApparentNameToCanonicalName)
  }
    .keys

  val reposToAskTransitively = moduleApparentNameToCanonicalName.values.filter { canonicalName ->
    bcrNameOfReposWithTransitiveNeeds.any { canonicalName.contains(it) }
  }

  val moduleApparentNameToCanonicalNameForNeededTransitiveRules =
    reposToAskTransitively
      .let {
        moduleResolver.getRepoMappings(it)
      }.values
      .reduceOrNull { acc, map -> acc + map }
      .orEmpty()

  return BzlmodRepoMapping(
    mapOf(),
    moduleApparentNameToCanonicalNameForNeededTransitiveRules + moduleApparentNameToCanonicalName,
    mapOf(),
    setOf(),
  )
}

internal suspend fun extendRepoMappingByPathInfo(
  nameMapping: RepoMapping,
  projectView: ProjectView,
  bazelRunner: BazelRunner,
  bazelInfo: BazelInfo,
  taskLogger: BazelTaskLogger,
  knownResolved: Map<String, ShowRepoResult?>,
  taskId: TaskId,
): RepoMapping {
  val moduleApparentNameToCanonicalName = (nameMapping as? BzlmodRepoMapping)?.apparentRepoNameToCanonicalName ?: return RepoMappingDisabled
  val knownRepoDefinitions = knownResolved.values.filterNotNull().associateBy { it.name }

  val moduleCanonicalNameToLocalPath = mutableMapOf<String, Path>()
  val knownNonLocalRepoNames = mutableSetOf<String>()
  val moduleResolver = ModuleResolver(bazelRunner, projectView, taskId)

  val (known, unknown) = projectView.externalRepositoriesTreatedAsInternal.partition { name ->
    moduleApparentNameToCanonicalName[name]?.let { knownRepoDefinitions.containsKey(it) } ?: false
  }
  val knownCanonicalNames = known.map { moduleApparentNameToCanonicalName[it] }
  val resolvedModules =
    moduleResolver.resolveModules(unknown, bazelInfo).result + knownRepoDefinitions.filter { (k, v) -> knownCanonicalNames.contains(k) }

  resolvedModules.forEach { externalRepo, showRepoResult ->
    try {
      when (showRepoResult) {
        is ShowRepoResult.LocalRepository -> moduleCanonicalNameToLocalPath[showRepoResult.name] = Path(showRepoResult.path)
        else -> {
          taskLogger.warn("Tried to import external module $externalRepo, but it was not `local_path_override`: $showRepoResult")
          knownNonLocalRepoNames.add(externalRepo)
        }
      }
    }
    catch (e: Exception) {
      taskLogger.error(e.toString())
    }
  }

  knownResolved.forEach { externalRepo, showRepoResult ->
    if (!(showRepoResult is ShowRepoResult.LocalRepository)) {
      knownNonLocalRepoNames.add(externalRepo)
    }
  }

  val moduleCanonicalNameToPath = moduleCanonicalNameToLocalPath.toMutableMap()
  for (canonicalName in moduleApparentNameToCanonicalName.values) {
    if (canonicalName == "") {
      moduleCanonicalNameToPath[canonicalName] = bazelInfo.workspaceRoot
      continue
    }
    val localPath = moduleCanonicalNameToLocalPath[canonicalName]
    val repoPath =
      if (localPath != null) {
        bazelInfo.workspaceRoot.resolve(localPath)
      }
      else {
        // See https://bazel.build/external/overview#directory-layout
        bazelInfo.outputBase.resolve("external").resolve(canonicalName)
      }
    moduleCanonicalNameToPath[canonicalName] = repoPath
  }

  return BzlmodRepoMapping(
    moduleCanonicalNameToLocalPath,
    moduleApparentNameToCanonicalName,
    moduleCanonicalNameToPath,
    knownNonLocalRepoNames,
  )
}


internal suspend fun calculateRepoMapping(
  projectView: ProjectView,
  bazelRunner: BazelRunner,
  bazelInfo: BazelInfo,
  taskLogger: BazelTaskLogger,
  taskId: TaskId,
): RepoMapping {
  return extendRepoMappingByPathInfo(
    calculateRepoNameMappingOnly(projectView, bazelRunner, bazelInfo, taskLogger, taskId),
    projectView, bazelRunner, bazelInfo, taskLogger, mapOf(), taskId,
  )
}

internal suspend fun extendRepoMapping(
  project: Project,
  server: BazelServerFacade,
  repoMapping: RepoMapping,
  targetLabels: Collection<Label>,
  taskId: TaskId,
  knownDefinitions: Map<String, ShowRepoResult?>,
): RepoMapping {
  return when (repoMapping) {
    is RepoMappingDisabled -> RepoMappingDisabled
    is BzlmodRepoMapping -> {
      // If we discovered new repositories in the transitive dependencies, verify if some of
      // them are local repositories and update our mapping to local paths accordingly.
      // Additionally, for those newly discovered local repositories, update the path to
      // point to the source tree (rather than the output map).
      val involvedRepos = targetLabels.mapNotNull { (it as? ResolvedLabel)?.repo as? Canonical }.distinct()
      val needsPath = involvedRepos
        .filter { !(repoMapping.nonLocalCanonicalRepoNames.contains(it.repoName)) }
        .filter { !(repoMapping.canonicalRepoNameToLocalPath.contains(it.repoName)) }
        .map { it.toString() }
      val knownAbsolute = knownDefinitions.mapNotNull { it.value?.let { "@@${it.name}" to it}}.toMap()
      val allKnownDefinition = knownDefinitions + knownAbsolute
      val toQuery = needsPath.filter { it !in allKnownDefinition }
      val queriedDescriptions = if (toQuery.isEmpty()) emptyMap()
      else project.syncConsole.withSubtask(
        subtaskId = taskId.subTask("resolve_external_repositories"),
        message = BazelBackendBundle.message("console.task.sync.external.repositories", toQuery.size),
      ) { subtaskId ->
        server.showRepos(toQuery, subtaskId).result
      }
      val extraRepositoryDescriptions =
        queriedDescriptions + needsPath.mapNotNull { name -> allKnownDefinition[name]?.let { name to it} }.toMap()
      val extraPaths = extraRepositoryDescriptions.map { (name, description) ->
        when (description) {
          is ShowRepoResult.LocalRepository
            if description.name != BAZEL_TOOLS_REPO_NAME -> mapOf(description.name to Path(description.path))

          else -> mapOf()
        }
      }.reduceOrNull { acc, map -> acc + map }
        .orEmpty()
      val extraPathsResolved = extraPaths.mapValues { (_, path) -> server.bazelInfo.workspaceRoot.resolve(path) }
      val extraNonLocalCanonicalRepoNames = extraRepositoryDescriptions.values.filterNotNull()
        .map { it.name }.filter { it !in extraPaths }
      // `bazel mod show_repo` does not describe every repository, for example `@@bazel_tools`.
      // add such a repository as non-local, so that the next sync does not ask Bazel again.
      val undescribedCanonicalRepoNames = needsPath.map { it.removePrefix("@@") }.filter { it !in extraPaths }
      BzlmodRepoMapping(
        repoMapping.canonicalRepoNameToLocalPath + extraPaths,
        repoMapping.apparentRepoNameToCanonicalName,
        repoMapping.canonicalRepoNameToPath + extraPathsResolved,
        repoMapping.nonLocalCanonicalRepoNames + extraNonLocalCanonicalRepoNames + undescribedCanonicalRepoNames,
      )
    }
  }
}
