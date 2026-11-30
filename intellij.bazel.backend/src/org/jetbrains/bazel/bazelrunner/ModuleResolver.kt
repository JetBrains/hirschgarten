package org.jetbrains.bazel.bazelrunner

import com.intellij.util.system.OS
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.annotations.VisibleForTesting
import org.jetbrains.bazel.commons.BazelInfo
import org.jetbrains.bazel.commons.gson.bazelGson
import org.jetbrains.bazel.languages.projectview.ProjectView
import org.jetbrains.bsp.protocol.TaskId

@ApiStatus.Internal
sealed interface ShowRepoResult {
  val name: String

  /**
   * ## @community:
   * # <builtin>
   * local_repository(
   *   name = "community~",
   *   path = "community",
   * )
   * # Rule community~ instantiated at (most recent call last):
   * #   <builtin> in <toplevel>
   */
  data class LocalRepository(override val name: String, val path: String) : ShowRepoResult

  data class HttpArchiveRepository(override val name: String, val urls: List<String>, val stripPrefix: String) : ShowRepoResult

  /**
   * Any other output that doesn't match the expected format but contains the name of the module.
   */
  data class Unknown(override val name: String) : ShowRepoResult
}

@ApiStatus.Internal
data class ResolvedModulesAndWarning(val result: Map<String, ShowRepoResult?>, val warnings: List<String>, val otherResults: Map<String, ShowRepoResult?> = emptyMap()) {
  class Builder(
    result: Map<String, ShowRepoResult?> = emptyMap(),
    warnings: List<String> = emptyList(),
  ) {
    private val result: MutableMap<String, ShowRepoResult?> = result.toMutableMap()
    private val warnings: MutableList<String> = warnings.toMutableList()

    fun update(other: ResolvedModulesAndWarning): Builder {
      result += other.result
      warnings += other.warnings
      return this
    }

    fun build(): ResolvedModulesAndWarning = ResolvedModulesAndWarning(result, warnings)
  }

  fun builder(): Builder = Builder(result, warnings)
}

@ApiStatus.Internal
class ModuleOutputParser {
  private fun extractAttribute(lines: List<String>, attributeName: String): String =
    lines
      .first { it.contains("$attributeName = ") }
      .substringAfter("$attributeName = \"")
      .substringBefore("\",")
      .trim()

  private fun extractAttributeList(lines: List<String>, attributeName: String): List<String> =
    lines.first { it.contains("$attributeName = ") }
      .substringAfter("$attributeName = [")
      .substringBefore("]")
      .split(",")
      .map { it.trim().removePrefix("\"").removeSuffix("\"") }

  private fun splitInfoGroups(lines: List<String>): Map<String, List<String>> {
    var groups = mutableMapOf<String, List<String>>()
    var currentGroup = mutableListOf<String>()
    var currentGroupName: String? = null
    for (line in lines) {
      if (line.startsWith("## ")) {
        if (currentGroupName != null) {
          groups[currentGroupName] = currentGroup
        }
        currentGroup = mutableListOf<String>()
        currentGroupName = line.substringAfter("## ").trim()
        if (currentGroupName.endsWith(":")) {
          currentGroupName = currentGroupName.substring(0, currentGroupName.length - 1)
        }
      }
      currentGroup.add(line)
    }
    if (currentGroupName != null) {
      groups[currentGroupName] = currentGroup
    }
    return groups
  }

  fun parseShowRepoStanza(stanza: List<String>): ShowRepoResult? {
    try {
      // No matter how the repository is defined, it will always have a name
      val name = extractAttribute(stanza, "name")

      val isLocalRepository = stanza.any { it.contains("local_repository(") }
      if (isLocalRepository) {
        val path = extractAttribute(stanza, "path")
        return ShowRepoResult.LocalRepository(name, path)
      }
      else if (stanza.any { it.contains("http_archive") }) {
        val urls = extractAttributeList(stanza, "urls")
        val stripPrefix = extractAttribute(stanza, "strip_prefix")
        return ShowRepoResult.HttpArchiveRepository(name, urls, stripPrefix)
      }
      else {
        return ShowRepoResult.Unknown(name)
      }
    }
    catch (e: Exception) {
      return null
    }
  }

  fun parseJsonRepoDescription(jsonText: String): ResolvedModulesAndWarning {
    if (jsonText.isEmpty()) return ResolvedModulesAndWarning(emptyMap(), emptyList()) // ignore empty lines that might be included in the output

    try {
      val description = bazelGson.fromJson<JsonProto.Repository>(jsonText, JsonProto.Repository::class.java)
      if (description.canonicalName == null) return ResolvedModulesAndWarning(emptyMap(), listOf("Incomplete Respository Description $description"))
      val key = description.moduleKey ?: description.canonicalName

      if (description.repoRuleName == "local_repository") {
        val pathValues = description.attribute.filter { it.name == "path" }.map { it.stringValue }.filterNotNull()
        if (pathValues.isEmpty()) return ResolvedModulesAndWarning(
          mapOf(key to ShowRepoResult.Unknown(description.canonicalName)),
          listOf(),
        )
        return ResolvedModulesAndWarning(mapOf(key to ShowRepoResult.LocalRepository(description.canonicalName, pathValues.last())), listOf())
      }
      else if (description.repoRuleName == "http_archive") {
        return ResolvedModulesAndWarning(mapOf(
          key to ShowRepoResult.HttpArchiveRepository(
            description.canonicalName,
            description.attribute.filter { it.name == "urls" }.flatMap { it.stringListValue ?: emptyList() },
            description.attribute.filter { it.name == "strip_prefix" }.mapNotNull { it.stringValue }.firstOrNull() ?: "",
          ),
        ),
          listOf())
      }
      return ResolvedModulesAndWarning(mapOf(key to ShowRepoResult.Unknown(description.canonicalName)), listOf())
    }
    catch (ex: Throwable) {
      return ResolvedModulesAndWarning(mapOf(), listOf("Could not parse repository json description: $jsonText"))
    }
  }

  fun parseShowRepoResults(bazelProcessResult: BazelProcessResult, isJson: Boolean): ResolvedModulesAndWarning {
    if (!isJson) {
      return ResolvedModulesAndWarning(splitInfoGroups (bazelProcessResult.stdoutLines).mapValues { (_, stanza) -> parseShowRepoStanza(stanza) }, emptyList())
    }
    // The output is new-line-delimited JSON, i.e., each line is a JSON description of one repository.
    val builder = ResolvedModulesAndWarning.Builder(mapOf(), emptyList())
    bazelProcessResult.stdoutLines
      .map { parseJsonRepoDescription(it) }
      .forEach { builder.update(it) }
    return builder.build()
  }
}

@VisibleForTesting
@ApiStatus.Internal
class ModuleResolver(
  private val bazelRunner: BazelRunner,
  private val projectView: ProjectView,
  private val taskId: TaskId,
) {
  private val gson = bazelGson
  private val moduleOutputParser = ModuleOutputParser()

  /**
   * The name can be @@repo, @repo or repo. It will be resolved in the context of the main workspace.
   */
  suspend fun resolveModules(unsortedModuleNames: List<String>, bazelInfo: BazelInfo): ResolvedModulesAndWarning {
    if (unsortedModuleNames.isEmpty()) return ResolvedModulesAndWarning(emptyMap(),
                                                                        emptyList()) // avoid bazel call if no information is needed
    val moduleNames = unsortedModuleNames.sorted().distinct()
    val supportsAllRequest = (bazelInfo.release.major >= 9 || (bazelInfo.release.major == 8 && bazelInfo.release.minor >= 6))
    // The `--all_repos` output names each repository by its canonical name, so only canonical requests can be matched.
    val allNamesCanonical = moduleNames.all { it.startsWith("@@") }
    if (supportsAllRequest && allNamesCanonical && moduleNames.size > USE_ALL_THRESHOLD) {
      // `--all_repos` returns all repositories of the module graph, so keep only the requested ones.
      return resolveOneModuleBatch(moduleNames, bazelInfo, requestAll = true).onlyRepositories(moduleNames)
    }
    val builder = ResolvedModulesAndWarning.Builder()
    batchModules(moduleNames)
      .map { resolveOneModuleBatch(it, bazelInfo, requestAll = false) }
      .forEach { builder.update(it) }
    return builder.build()
  }

  /**
   * Resolve one batch of modules.
   */
  private suspend fun resolveOneModuleBatch(moduleNames: List<String>, bazelInfo: BazelInfo, requestAll: Boolean) : ResolvedModulesAndWarning {
    var currentModuleNames = moduleNames
    val excludedRepos = mutableMapOf<String, ShowRepoResult?>()
    val warnings = mutableListOf<String>()

    while (true) {
      val json_output = bazelInfo.release.major >= 9
      val command =
        bazelRunner.buildBazelCommand(projectView) {
          showRepo {
            if (json_output) {
              options.add("--output=streamed_jsonproto")
            }
            if (requestAll) {
              options.add("--all_repos")
            } else {
              options.addAll(currentModuleNames)
            }
          }
        }
      val processResult =
        bazelRunner
          .runBazelCommand(command, taskId, logProcessOutput = false)
          .waitAndGetResult()
      if (bazelInfo.isWorkspaceEnabled && processResult.isNotSuccess) {
        // work around https://github.com/bazelbuild/bazel/issues/28601
        // Parse the error to identify the bad repo and retry the batch without it,
        // falling back to per-repo resolution for unrecognized errors.
        val badRepo = extractBadRepoFromError(processResult)
        if (badRepo != null && currentModuleNames.size > 1 && badRepo in currentModuleNames) {
          excludedRepos[badRepo] = null
          warnings.add("Bazel failed to show_repo $badRepo: excluded from batch and skipped")
          currentModuleNames = currentModuleNames.filter { it != badRepo }
          if (requestAll) {
             // When switching from requesting all repositories to requesting individual repositories,
             // we have to ensure we're not exceeding limits and batch accordingly.
            val builder = ResolvedModulesAndWarning.Builder().update(ResolvedModulesAndWarning(excludedRepos, warnings))
            batchModules(currentModuleNames)
              .map { resolveOneModuleBatch(it, bazelInfo, requestAll = false) }
              .forEach { builder.update(it) }
            return builder.build()
          }
          continue
        }
        if (currentModuleNames.size == 1) {
          // Failure of a request asking for a single repository, so we just answer that we don't know.
          excludedRepos[currentModuleNames[0]] = null
          warnings.add("Bazel failed to show_repo ${currentModuleNames[0]}:\n" +
            processResult.stdoutLines.joinToString("\n"))
          return ResolvedModulesAndWarning(excludedRepos, warnings)
        }
        val individualResults = resolveModulesIndividually(currentModuleNames, bazelInfo)
        return if (excludedRepos.isEmpty()) individualResults
               else individualResults.builder().update(ResolvedModulesAndWarning(excludedRepos, warnings)).build()
      }

      val parsed = moduleOutputParser.parseShowRepoResults(
        bazelProcessResult = processResult,
        isJson = json_output,
      ).let {
        if (processResult.isSuccess)
          it
        else
          it.copy(
            warnings = listOf(
              buildString {
                append("Project depends on broken modules; bazel failed to show_repo ")
                append(if (requestAll) "--all_repos" else currentModuleNames.joinToString())
                appendLine()
                append(processResult.stderrLines.joinToString("\n"))
              },
            ) + it.warnings,
          )
      }
      return if (excludedRepos.isEmpty()) parsed
             else parsed.builder().update(ResolvedModulesAndWarning(excludedRepos, warnings)).build()
    }
  }

  /**
   * Keeps the repositories in [canonicalModuleNames]. A described repository matches by its canonical name.
   * A `null` entry marks a requested repository that Bazel could not describe, so it matches by its key.
   */
  private fun ResolvedModulesAndWarning.onlyRepositories(canonicalModuleNames: List<String>): ResolvedModulesAndWarning {
    val names = canonicalModuleNames.toSet()
    val filteredResult = result.filter { (key, repository) -> if (repository == null) key in names else "@@${repository.name}" in names }
    return copy(
      result = filteredResult,
      otherResults = (result + otherResults).filter { (key, _) -> key !in filteredResult}
    )
  }

  private suspend fun resolveModulesIndividually(moduleNames: List<String>, bazelInfo: BazelInfo): ResolvedModulesAndWarning {
    val builder = ResolvedModulesAndWarning.Builder()
    moduleNames
      .map { resolveOneModuleBatch(listOf(it), bazelInfo, requestAll = false) }
      .forEach { builder.update(it) }
    return builder.build()
  }

  /**
   * Obtains the mappings from apparent repo names to canonical repo names in the context of `canonicalRepoNames`.
   *
   * <canonicalRepoNames> is a list of canonical repo names without any leading @ characters.
   * The canonical repo name of the root module repository is the empty string.
   */
  suspend fun getRepoMappings(unsortedCanonicalRepoNames: List<String>): Map<String, Map<String, String>> {
    if (unsortedCanonicalRepoNames.isEmpty()) return emptyMap()
    val canonicalRepoNames = unsortedCanonicalRepoNames.sorted()
    canonicalRepoNames.forEach {
      if (it.startsWith('@')) error("Canonical repo name cannot contain '@' characters: $it")
    }

    val command =
      bazelRunner.buildBazelCommand(projectView) {
        dumpRepoMapping {
          options.addAll(canonicalRepoNames)
        }
      }
    val processResult =
      bazelRunner
        .runBazelCommand(command, taskId, logProcessOutput = false)
        .waitAndGetResult()

    if (processResult.isNotSuccess) {
      // dumpRepoMapping was added in Bazel 7.1.0, so it's going to fail with 7.0.0: https://github.com/bazelbuild/bazel/issues/20972
      error("dumpRepoMapping failed with output: ${processResult.stdoutLines.joinToString("\n")}")
    }
    try {
      return processResult.stdoutLines.map { line ->
        gson.fromJson<Map<String, String>>(line, Map::class.java)
      }.zip(canonicalRepoNames).associate { (map, canonicalRepoName) -> canonicalRepoName to map }
    }
    catch (ex: Throwable) {
      throw Error("Failed to parse repo mapping from bazel. Bazel output:\n${processResult.stdoutLines.joinToString("\n")}", ex)
    }
  }

  private fun batchModules(modules: List<String>): List<List<String>> {
    if (OS.CURRENT != OS.Windows) return modules.chunked(BATCH_SIZE_COUNT_POSIX)
    val batches = mutableListOf<List<String>>()
    var currentBatch = mutableListOf<String>()
    var currentBatchSize = 0
    for (moduleName in modules) {
      val moduleLength = moduleName.length + 3 // account for quoting and separating space
      if (currentBatchSize + moduleLength < BATCH_SIZE_CHARS_WINDOWS) {
        currentBatch.add(moduleName)
        currentBatchSize += moduleLength
      } else {
        batches.add(currentBatch)
        currentBatch = mutableListOf(moduleName)
        currentBatchSize = moduleLength
      }
    }
    if (currentBatch.size > 0) {
      batches.add(currentBatch)
    }
    return batches
  }

  companion object {
    private val BAD_REPO_PATTERNS = listOf(
      Regex("""In repo argument ([^\s:]+): no such repo\."""),
      Regex("""In repo argument ([^\s:]+): No repo visible as .* from @.* repository .*"""),
      Regex("""In repo argument ([^\s:]+): Module .* does not exist in the dependency graph\..*"""),
    )

    @VisibleForTesting
    fun extractBadRepoFromError(processResult: BazelProcessResult): String? =
      processResult.stderrLines
        .firstNotNullOfOrNull { line ->
          BAD_REPO_PATTERNS.firstNotNullOfOrNull { it.find(line)?.groupValues?.get(1) }
        }

    // Total size of the repository names that can fit into one batch.
    // Background: on Windows, the total command-line length is limited to 8191 characters, see
    // https://learn.microsoft.com/en-us/troubleshoot/windows-client/shell-experience/command-line-string-limitation
    // Let's leave roughly 2k characters for the (possibly qualified) path of the bazel binary, as well as other flags and arguments.
    const val BATCH_SIZE_CHARS_WINDOWS = 6_000

    // On non-windows systems, the length of the argument vector typically is the limiting factor. POSIX guarantees that limit
    // to be at least 4096. We have 3 arguments (bazel mod show_repo) as well as a couple of flags. Let's leave a bit of headroom.
    const val BATCH_SIZE_COUNT_POSIX = 4_000

    // Heuristically chosen threshold where requesting all repositories does not take much longer than requesting
    // this number of repositories specifically. Should be small enough that, assuming typical repository names, this
    // number of repositories does not exceed the batch length declared above.
    const val USE_ALL_THRESHOLD = 64
  }
}
