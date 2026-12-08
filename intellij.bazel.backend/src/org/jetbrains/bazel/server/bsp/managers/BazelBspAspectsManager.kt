package org.jetbrains.bazel.server.bsp.managers

import com.intellij.aspect.lib.AspectConfig
import com.intellij.aspect.lib.OutputGroups
import com.intellij.aspect.lib.Rules
import com.intellij.aspect.lib.deployAspectZip
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.bazelrunner.ShowRepoResult
import org.jetbrains.bazel.bazelrunner.params.BazelFlag.aspect
import org.jetbrains.bazel.bazelrunner.params.BazelFlag.buildManualTests
import org.jetbrains.bazel.bazelrunner.params.BazelFlag.keepGoing
import org.jetbrains.bazel.bazelrunner.params.BazelFlag.noRunValidations
import org.jetbrains.bazel.bazelrunner.params.BazelFlag.outputGroups
import org.jetbrains.bazel.bazelrunner.params.BazelFlag.remoteDownloadOutputsAll
import org.jetbrains.bazel.bazelrunner.params.BazelFlag.remoteDownloadOutputsTopLevel
import org.jetbrains.bazel.bazelrunner.params.BazelFlag.skipIncompatibleExplicitTargets
import org.jetbrains.bazel.bazelrunner.requestedOutputGroups
import org.jetbrains.bazel.commons.BazelRelease
import org.jetbrains.bazel.commons.BazelStatus
import org.jetbrains.bazel.commons.BzlmodRepoMapping
import org.jetbrains.bazel.commons.RepoMapping
import org.jetbrains.bazel.commons.TargetCollection
import org.jetbrains.bazel.commons.constants.Constants
import org.jetbrains.bazel.commons.toVersionString
import org.jetbrains.bazel.languages.projectview.ProjectView
import org.jetbrains.bazel.languages.projectview.allowManualTargetsSync
import org.jetbrains.bazel.languages.projectview.syncFlags
import org.jetbrains.bazel.server.bep.BepOutput
import org.jetbrains.bazel.server.bep.BepOutputBuilder
import org.jetbrains.bazel.server.sync.ExecuteService
import org.jetbrains.bazel.util.BazelRuleSet
import org.jetbrains.bazel.util.BazelRuleSetProvider
import org.jetbrains.bazel.util.isBundledFor
import org.jetbrains.bsp.protocol.TaskId
import java.nio.file.Path

@ApiStatus.Internal
data class BazelBspAspectsManagerResult(val bepOutput: BepOutput, val status: BazelStatus) {
  val isFailure: Boolean
    get() = status != BazelStatus.SUCCESS

  fun renameNamedSets(runNumber: Int): BazelBspAspectsManagerResult =
    BazelBspAspectsManagerResult(bepOutput.renameNamedSets(runNumber), status)

  fun merge(anotherResult: BazelBspAspectsManagerResult): BazelBspAspectsManagerResult = mergeAll(listOf(this, anotherResult))

  class Accumulator {
    private val bepOutput = BepOutputBuilder()
    private var status = BazelStatus.SUCCESS

    fun add(result: BazelBspAspectsManagerResult): Accumulator {
      bepOutput.add(result.bepOutput)
      status = status.merge(result.status)
      return this
    }

    fun build(): BazelBspAspectsManagerResult = BazelBspAspectsManagerResult(bepOutput.build(), status)
  }

  companion object {
    fun emptyResult(): BazelBspAspectsManagerResult = BazelBspAspectsManagerResult(BepOutput(), BazelStatus.SUCCESS)

    fun mergeAll(results: Iterable<BazelBspAspectsManagerResult>): BazelBspAspectsManagerResult = Accumulator().apply {
      results.forEach { add(it) }
    }.build()
  }
}

@ApiStatus.Internal
sealed interface RuleSetName
internal data class ApparentRulesetName(val name: String) : RuleSetName
internal data class CanonicalRulesetName(val name: String) : RuleSetName

@ApiStatus.Internal
data class RulesetInstance(val rulesetName: RuleSetName?, val ruleset: BazelRuleSet)

/**
 * @param onTargetBinDir gets the `BINDIR` make variable of the top-level target configuration, relative to the execution root.
 * The empty build of [fetchFilesFromOutputGroups] reports it.
 */
@ApiStatus.Internal
class BazelBspAspectsManager(
  private val workspaceRoot: Path,
  private val executeService: ExecuteService,
  private val bazelRelease: BazelRelease,
  private val onTargetBinDir: (String) -> Unit = {},
) {
  fun calculateRulesets(
    externalRulesetNames: List<String>,
    externalRulesetDefinitions: Map<String, ShowRepoResult?>,
    externalAutoloads: List<String>,
  ): List<RulesetInstance> {
    // All our canonical rulesets either have empty strip_prefix or strip the top-level directory (consiting of rule name plus version).
    // Filter out sub-rules which are built from the same archive, but stripping out top-level directory plus a subdirectory.
    val externalTopLevelHttpArchives = externalRulesetDefinitions.filter { (it.value as? ShowRepoResult.HttpArchiveRepository)?.stripPrefix?.indexOf('/') == -1  }
    val httpArchiveUpstreamURLsByCanonicalName =
      externalTopLevelHttpArchives.values.mapNotNull { definition -> (definition as? ShowRepoResult.HttpArchiveRepository)?.let { it.name to it.urls } }
    val canonicalRepoByHostLocation =
      httpArchiveUpstreamURLsByCanonicalName.flatMap { (k, v) -> v.map { Pair(k, it) } }.associateBy { it.second }
        .mapValues { (k, v) -> v.first }
    return BazelRuleSetProvider.all()
      .mapNotNull { ruleSet ->
        ruleSet.hostLocations.firstNotNullOfOrNull { location -> canonicalRepoByHostLocation.keys.firstOrNull { it.startsWith(location) } }
          ?.let {
            if (!versionMatch(ruleSet,it)) {
              // We have identified the rule, but it is the wrong version. If it cannot be used in bundled form,
              // we cannot use it at all.
              if (ruleSet.isBundledFor(bazelRelease, externalAutoloads)) {
                return@mapNotNull RulesetInstance(null, ruleSet)
              } else {
                return@mapNotNull null
              }
            }
            return@mapNotNull RulesetInstance(canonicalRepoByHostLocation[it]?.let { CanonicalRulesetName(it) }, ruleSet)
          }
        val rulesetName = ruleSet.rulesetNames.firstOrNull { it in externalRulesetNames }
        rulesetName?.let {
          return@mapNotNull RulesetInstance(ApparentRulesetName(it), ruleSet)
        }
        if (ruleSet.isBundledFor(bazelRelease, externalAutoloads)) {
          return@mapNotNull RulesetInstance(null, ruleSet)
        }
        null
      }
  }

  private fun versionMatch(ruleSet: BazelRuleSet, hostLocation: String): Boolean {
    if (ruleSet.versionRegex == null || ruleSet.minimalVersion == null) return true // no version constraint
    val match = ruleSet.versionRegex.matchEntire(hostLocation)
    if (match == null) return false // versioning scheme outside  the supported one
    val version = match.groupValues[1].toIntOrNull() ?: 0
    return version >= ruleSet.minimalVersion
  }

  fun deployIntelliJAspect(
    ruleSetInstances: List<RulesetInstance>,
    bazelRelease: BazelRelease,
    repoMapping: RepoMapping,
    aspectAttrs: List<String>?,
    dropNoIde: Boolean,
  ) {
    val ruleNameMapping = ruleSetInstances.mapNotNull {
      // As the versions of rules_java for bazel 7 do not provide full information, we
      // prefer to the builtin rules.
      if ((it.ruleset.aspectLanguage == Rules.JAVA) && (bazelRelease.major <= 7)) return@mapNotNull null
      val canonicalRuleName = it.calculateCanonicalName(repoMapping) ?: return@mapNotNull null
      it.ruleset.aspectLanguage to "@${canonicalRuleName}"
    }.toMap()

    // Languages for which the built-in rule set (bazel 8 and earlier) is used.
    // As the versions of rules_java for bazel 7 do not provide full information, we
    // prefer to the builtin rules.
    val builtInLanguages = ruleSetInstances.filter {
      it.calculateCanonicalName(repoMapping) == null
    }.map { it.ruleset.aspectLanguage }.toSet() + (if (bazelRelease.major <= 7) setOf(Rules.JAVA) else setOf())

    deployAspectZip(
      workspaceRoot,
      Path.of(Constants.DOT_BAZELBSP_DIR_NAME),
      AspectConfig(
        bazelVersion = bazelRelease.toVersionString(),
        repoMapping = ruleNameMapping,
        useBuiltin = builtInLanguages,
        rulesets = ruleSetInstances.map { it.ruleset.aspectLanguage }.toSet(),
        attrAspects = aspectAttrs,
        dropNoIde = dropNoIde,
      ),
    )
  }

  private fun RulesetInstance.calculateCanonicalName(repoMapping: RepoMapping): String? =
    when {
      // If the name is already a conical one, we can take it; however we have the canonical name without
      // prefix, so we have to add @ to indicate it as canonical, as the template adds a single @ as prefix.
      (rulesetName as? CanonicalRulesetName) != null -> "@${rulesetName.name}"
      // bazel mod dump_repo_mapping returns everything without @@
      // and in aspects we have a @ prefix
      repoMapping is BzlmodRepoMapping && (rulesetName as? ApparentRulesetName) != null ->
        repoMapping.apparentRepoNameToCanonicalName[rulesetName.name]?.let { "@$it" } ?: rulesetName.name

      else -> (rulesetName as? ApparentRulesetName)?.name
    }

  suspend fun fetchFilesFromOutputGroups(
    targetsSpec: TargetCollection,
    aspects: List<String>,
    outputGroups: List<String>,
    projectView: ProjectView,
    taskId: TaskId,
  ): BazelBspAspectsManagerResult {
    if (targetsSpec.values.isEmpty()) return BazelBspAspectsManagerResult(BepOutput(), BazelStatus.SUCCESS)
    val defaultFlags =
      listOf(
        aspect(aspects.joinToString(",") { resolveAspectLabel(it) }),
        outputGroups(outputGroups),
        keepGoing(),
        // Validations don't contribute to the project model and only slow down sync, so disable them.
        noRunValidations(),
        skipIncompatibleExplicitTargets()
      )
    val allowManualTargetsSyncFlags = if (projectView.allowManualTargetsSync) listOf(buildManualTests()) else emptyList()
    val syncFlags = projectView.syncFlags

    val flagsToUse = defaultFlags + allowManualTargetsSyncFlags + syncFlags

    val emptyBuild = executeService.buildTargetsWithBep(
      // WARNINGs are intentionally not filtered here: this empty build is the first invocation of a sync and is
      // where Bazel reports "discarding analysis cache" when build options changed. We need that warning to reach
      // BepServer for FUS. The resulting empty-target-set warning is dropped from the UI by isEmptyTargetSetWarning.
      // See https://github.com/bazelbuild/bazel/issues/6811
      targetsSpec = TargetCollection(listOf()),
      extraFlags = flagsToUse,
      taskId = taskId,
    )

    emptyBuild.bepOutput.targetBinDir?.let(onTargetBinDir)
    val options = emptyBuild.bepOutput.options
    val existingBuildTagFilters = options.lastOrNull { it.startsWith("--build_tag_filters=") }?.removePrefix("--build_tag_filters=")

    return executeService
      .buildTargetsWithBep(
        targetsSpec = targetsSpec,
        extraFlags = flagsToUse + remoteDownloadOverride(options) +
                     listOf("--build_tag_filters=" + existingBuildTagFilters?.let { "$it," }.orEmpty() + "-${Constants.NO_IDE}"),
        taskId = taskId,
      ).let {
        val bepOutput = it.bepOutput
        if (bepOutput.buildToolVersion == BazelRelease.FALLBACK_VERSION) {
          bepOutput.buildToolVersion = bazelRelease
        }
        BazelBspAspectsManagerResult(bepOutput, it.processResult.bazelStatus)
      }
  }
}

/**
 * Returns the `--remote_download_outputs` flags that the aspect build adds to the effective [options].
 *
 * A build of the `intellij-info` output group alone gets `all`: its actions only write files locally, so `all` downloads nothing more.
 * With `all`, Bazel also does not record each top-level output for download, and this work is slow for large projects.
 * Any other build gets at least `toplevel`, so that the requested output files are downloaded.
 * The output groups come from [options], so the `--output_groups` flags of the project view also count.
 * The aspect build sets `--norun_validations`, so the validation output group does not prevent `all`.
 */
@ApiStatus.Internal
fun remoteDownloadOverride(options: List<String>): List<String> =
  when {
    requestedOutputGroups(options) == setOf(OutputGroups.INFO.groupName) -> listOf(remoteDownloadOutputsAll())
    options.lastOrNull { it.startsWith("--remote_download_outputs=") } == "--remote_download_outputs=minimal" ->
      listOf(remoteDownloadOutputsTopLevel())
    // keep a higher value or the default (toplevel)
    else -> emptyList()
  }

/** Returns the label of an aspect deployed to the `.bazelbsp` directory. */
@ApiStatus.Internal
fun resolveAspectLabel(aspect: String): String = "//${Constants.DOT_BAZELBSP_DIR_NAME}/$aspect"
