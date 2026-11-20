package org.jetbrains.bazel.fixtures

import com.intellij.util.containers.MultiMap
import com.jetbrains.cidr.lang.workspace.compiler.GCCCompilerKind
import com.jetbrains.cidr.lang.workspace.compiler.OCCompilerKind
import org.jetbrains.bazel.clion.sync.CC_LANGUAGE_CLASS
import org.jetbrains.bazel.clion.sync.CcBuildTarget
import org.jetbrains.bazel.clion.sync.CcToolchainBuildTarget
import org.jetbrains.bazel.commons.BazelInfo
import org.jetbrains.bazel.commons.RuleType
import org.jetbrains.bazel.commons.TargetKind
import org.jetbrains.bazel.label.DependencyLabel
import org.jetbrains.bazel.label.DependencyLabelKind
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.sync.workspace.snapshot.OutputLocationCollectionBuilder
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceAspectIds
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceConfigurationId
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceSnapshot
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import org.jetbrains.bazel.sync.workspace.snapshot.hasBuildData
import org.jetbrains.bazel.test.framework.testproject.TestRepositoriesBuilder
import org.jetbrains.bazel.test.framework.testproject.TestSnapshotBuilder
import org.jetbrains.bazel.test.framework.testproject.testProjectBazelInfo
import org.jetbrains.bazel.test.framework.testproject.testWorkspaceSnapshot
import org.jetbrains.bazel.test.framework.target.TestBuildTarget
import org.jetbrains.bazel.workspace.model.test.framework.TEST_OUTPUT_ROOT
import org.jetbrains.bsp.protocol.BuildTarget
import org.jetbrains.bsp.protocol.OutputLocation
import org.jetbrains.bsp.protocol.OutputLocationCollection
import org.jetbrains.bsp.protocol.OutputLocationParserWithoutHardlink
import org.jetbrains.bsp.protocol.StringsCollection
import org.jetbrains.bsp.protocol.extractData
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText

/**
 * Declares a small C and C++ target graph and builds a [WorkspaceSnapshot] from it.
 *
 * Use it to test one import step without a Bazel run or a project. Every setter
 * of the DSL is a function. A setter that takes a vararg appends, and a setter that
 * takes one value replaces.
 *
 * ```
 * val snapshot = ccProject {
 *   val toolchain = ccToolchain { label("//toolchain:toolchain") }
 *
 *   ccBinary {
 *     label("//main:main")
 *     srcs("main/main.cc")
 *     copts("-Wall")
 *     deps(toolchain)
 *   }
 * }
 * ```
 */
internal fun ccProject(
  bazelInfo: BazelInfo = CC_TEST_BAZEL_INFO,
  repositories: TestRepositoriesBuilder.() -> Unit = {},
  declare: CcProjectBuilder.() -> Unit,
): WorkspaceSnapshot {
  return testWorkspaceSnapshot(bazelInfo) {
    repositories(repositories)
    ccTargets(declare)
  }
}

/** Adds the targets of a [CcProjectBuilder] declaration to the snapshot. */
internal fun TestSnapshotBuilder.ccTargets(declare: CcProjectBuilder.() -> Unit) {
  targets(CcProjectBuilder().apply(declare).targets)
}

internal val CC_TEST_BAZEL_INFO: BazelInfo =
  testProjectBazelInfo(workspaceRoot = Path.of("/execroot"), outputBase = Path.of("/execroot"), execRoot = Path.of("/execroot"))

internal class CcProjectBuilder {

  internal val targets = mutableListOf<BuildTarget>()

  private val defaultToolchain: BuildTarget by lazy { ccToolchain { } }

  fun ccLibrary(declare: CcTargetBuilder.() -> Unit): BuildTarget = ccTarget("cc_library", RuleType.LIBRARY, declare)

  fun ccBinary(declare: CcTargetBuilder.() -> Unit): BuildTarget = ccTarget("cc_binary", RuleType.BINARY, declare)

  fun ccTest(declare: CcTargetBuilder.() -> Unit): BuildTarget = ccTarget("cc_test", RuleType.TEST, declare)

  private fun ccTarget(kind: String, ruleType: RuleType, declare: CcTargetBuilder.() -> Unit): BuildTarget {
    return CcTargetBuilder(kind, ruleType).apply(declare).build(::defaultToolchain).also(targets::add)
  }

  fun ccToolchain(declare: CcToolchainBuilder.() -> Unit): BuildTarget {
    return CcToolchainBuilder().apply(declare).build().also(targets::add)
  }

  fun plainTarget(declare: PlainTargetBuilder.() -> Unit): BuildTarget {
    return PlainTargetBuilder().apply(declare).build().also(targets::add)
  }
}

internal class CcTargetBuilder(private val kind: String, private val ruleType: RuleType) {

  private var label: String? = null
  private var configurationId: String? = null
  private var repository: String? = null
  private val aspectIds = mutableListOf<String>()

  private val srcs = mutableListOf<OutputLocation>()
  private val hdrs = mutableListOf<OutputLocation>()
  private val textualHdrs = mutableListOf<OutputLocation>()
  private val privateHdrs = mutableListOf<OutputLocation>()
  private val copts = mutableListOf<String>()
  private val conlyopts = mutableListOf<String>()
  private val cxxopts = mutableListOf<String>()
  private val defines = mutableListOf<String>()
  private val includes = mutableListOf<String>()
  private val quoteIncludes = mutableListOf<String>()
  private val systemIncludes = mutableListOf<String>()
  private val deps = MultiMap<DependencyLabelKind, BuildTarget>()
  private var useDefaultToolchain = true
  private var useRuleContext = true

  fun label(label: String) {
    this.label = label
  }

  fun configurationId(configurationId: String) {
    this.configurationId = configurationId
  }

  /** Puts the files of the target, except the generated ones, into the external repository [canonicalName]. */
  fun repository(canonicalName: String) {
    repository = canonicalName
  }

  /** Marks the target as a target that an aspect created. */
  fun aspectIds(vararg ids: String) {
    aspectIds += ids
  }

  fun srcs(vararg paths: String, generated: Boolean = false) {
    srcs += sourceLocations(paths, generated)
  }

  /** Declares a header. It reaches both the rule context and the compilation context. */
  fun hdrs(vararg paths: String, generated: Boolean = false) {
    hdrs += sourceLocations(paths, generated)
  }

  /** Declares a textual header. It reaches both the rule context and the compilation context. */
  fun textualHdrs(vararg paths: String, generated: Boolean = false) {
    textualHdrs += sourceLocations(paths, generated)
  }

  /** Declares a header that the rule attributes do not report, the way a private header is. */
  fun privateHdrs(vararg paths: String, generated: Boolean = false) {
    privateHdrs += sourceLocations(paths, generated)
  }

  fun copts(vararg options: String) {
    copts += options
  }

  fun conlyopts(vararg options: String) {
    conlyopts += options
  }

  fun cxxopts(vararg options: String) {
    cxxopts += options
  }

  fun defines(vararg defines: String) {
    this.defines += defines
  }

  fun includes(vararg paths: String) {
    includes += paths
  }

  fun quoteIncludes(vararg paths: String) {
    quoteIncludes += paths
  }

  fun systemIncludes(vararg paths: String) {
    systemIncludes += paths
  }

  fun deps(vararg targets: BuildTarget) {
    deps(DependencyLabelKind.COMPILE, *targets)
  }

  fun deps(kind: DependencyLabelKind, vararg targets: BuildTarget) {
    deps.putValues(kind, targets.toList())
  }

  fun noToolchain() {
    useDefaultToolchain = false
  }

  fun noRuleContext() {
    useRuleContext = false
  }

  internal fun build(defaultToolchain: () -> BuildTarget): BuildTarget {
    val label = requireNotNull(label)

    if (useDefaultToolchain && deps.values().none { it.hasBuildData<CcToolchainBuildTarget>() }) {
      deps(DependencyLabelKind.TOOLCHAIN, defaultToolchain())
    }

    val hdrs = hdrs.map(::sourceOfRepository)
    val textualHdrs = textualHdrs.map(::sourceOfRepository)
    val directHeaders = hdrs + textualHdrs + privateHdrs.map(::sourceOfRepository)
    val allHeaders = (hdrs + textualHdrs).toMutableList()
    val allIncludes = includes.map(OutputLocationParserWithoutHardlink::parseExecrootPath).toMutableList()
    val allQuoteIncludes = quoteIncludes.map(OutputLocationParserWithoutHardlink::parseExecrootPath).toMutableList()
    val allSystemIncludes = systemIncludes.map(OutputLocationParserWithoutHardlink::parseExecrootPath).toMutableList()

    for (dep in deps.values()) {
      dep.extractData<CcBuildTarget>()?.let { data ->
        allHeaders.addAll(data.compilationContext.headers.getOutputLocations())
        allIncludes.addAll(data.compilationContext.includes.getOutputLocations())
        allQuoteIncludes.addAll(data.compilationContext.quoteIncludes.getOutputLocations())
        allSystemIncludes.addAll(data.compilationContext.systemIncludes.getOutputLocations())
      }
      dep.extractData<CcToolchainBuildTarget>()?.let { data ->
        allSystemIncludes.addAll(data.builtInIncludeDirectories.getOutputLocations())
      }
    }

    allIncludes.add(OutputLocation.Workspace(packagePathOf(label)))

    return TestBuildTarget(
      key = targetKey(label, configurationId, aspectIds),
      kind = TargetKind(kind = kind, languageClasses = setOf(CC_LANGUAGE_CLASS), ruleType = ruleType),
      dependencies = deps.entrySet().flatMap { it.value.map { target -> DependencyLabel(target.key, it.key) } },
      sources = locations(srcs.map(::sourceOfRepository)),
      data = listOf(
        CcBuildTarget(
          ruleContext = if (!useRuleContext) null else CcBuildTarget.RuleContext(
            headers = locations(hdrs),
            textualHeaders = locations(textualHdrs),
            copts = StringsCollection.of(copts),
            conlyopts = StringsCollection.of(conlyopts),
            cxxopts = StringsCollection.of(cxxopts),
            args = StringsCollection.EMPTY,
            includePrefix = "",
            stripIncludePrefix = "",
          ),
          compilationContext = CcBuildTarget.CompilationContext(
            headers = locations(allHeaders),
            directHeaders = locations(directHeaders),
            defines = StringsCollection.of(defines),
            includes = locations(allIncludes),
            quoteIncludes = locations(allQuoteIncludes),
            systemIncludes = locations(allSystemIncludes),
          ),
        ),
      ),
    )
  }

  /** Turns a location of the main repository into a source file of [repository], when the target has one. */
  private fun sourceOfRepository(location: OutputLocation): OutputLocation {
    val repository = repository
    return if (repository != null && location is OutputLocation.Workspace) OutputLocation.External(repository, location.relativePath) else location
  }
}

internal class CcToolchainBuilder {

  private var label: String = "//toolchain:toolchain"
  private var configurationId: String? = null
  private var compilerName: String = "gcc"
  private var cCompiler: String = "/usr/bin/gcc"
  private var cppCompiler: String = "/usr/bin/g++"
  private var compilerKind: OCCompilerKind = GCCCompilerKind
  private var sysroot: String? = null
  private var xcodeInfo: OutputLocation? = null

  private val cOptions = mutableListOf<String>()
  private val cppOptions = mutableListOf<String>()
  private val builtinIncludes = mutableListOf<String>()
  private val env = LinkedHashMap<String, String>()

  fun label(label: String) {
    this.label = label
  }

  fun configurationId(configurationId: String) {
    this.configurationId = configurationId
  }

  fun compilerName(compilerName: String) {
    this.compilerName = compilerName
  }

  fun compiler(path: String) {
    cCompiler = path
    cppCompiler = path
  }

  fun compilerKind(compilerKind: OCCompilerKind) {
    this.compilerKind = compilerKind
  }

  fun sysroot(path: String) {
    sysroot = path
  }

  fun xcodeInfo(developerDir: String, sdkRoot: String, xcodeVersion: String = "") {
    val fakeXCodeInfoFile = Files.createTempFile("xcode.", "info")
    fakeXCodeInfoFile.writeText("DEVELOPER_DIR=${developerDir}\u0000SDKROOT=${sdkRoot}\u0000XCODE_VERSION_OVERRIDE=${xcodeVersion}\u0000")
    xcodeInfo = OutputLocation.Host(fakeXCodeInfoFile.toString())
  }

  fun cOptions(vararg options: String) {
    cOptions += options
  }

  fun cppOptions(vararg options: String) {
    cppOptions += options
  }

  fun builtinIncludes(vararg paths: String) {
    builtinIncludes += paths
  }

  /** Sets both the C and the C++ environment. */
  fun env(vararg entries: Pair<String, String>) {
    env.putAll(entries)
  }

  internal fun build(): BuildTarget = TestBuildTarget(
    key = targetKey(label, configurationId),
    kind = TargetKind(kind = "cc_toolchain_alias", languageClasses = setOf(CC_LANGUAGE_CLASS), ruleType = RuleType.UNKNOWN),
    data = listOf(
      CcToolchainBuildTarget(
        targetName = "toolchain",
        compilerName = compilerName,
        cppOption = StringsCollection.of(cppOptions),
        cOption = StringsCollection.of(cOptions),
        cCompiler = OutputLocationParserWithoutHardlink.parseExecrootPath(cCompiler),
        cppCompiler = OutputLocationParserWithoutHardlink.parseExecrootPath(cppCompiler),
        allFiles = listOf(
          OutputLocationParserWithoutHardlink.parseExecrootPath(cCompiler),
          OutputLocationParserWithoutHardlink.parseExecrootPath(cppCompiler),
        ),
        builtInIncludeDirectories = locations(builtinIncludes.map(OutputLocation::Workspace)),
        sysroot = sysroot?.let(OutputLocationParserWithoutHardlink::parseExecrootPath),
        cEnvironment = env,
        cppEnvironment = env,
        xcodeInfo = xcodeInfo,
      ),
    ),
  )
}

internal class PlainTargetBuilder {

  private var label: String? = null
  private var configurationId: String? = null
  private var kind: String = "plain"
  private var ruleType: RuleType = RuleType.UNKNOWN
  private val deps = mutableListOf<DependencyLabel>()
  private val srcs = mutableListOf<OutputLocation>()

  fun label(label: String) {
    this.label = label
  }

  fun kind(kind: String, ruleType: RuleType) {
    this.kind = kind
    this.ruleType = ruleType
  }

  fun configurationId(configurationId: String?) {
    this.configurationId = configurationId
  }

  fun deps(vararg targets: WorkspaceTargetKey) {
    deps(DependencyLabelKind.COMPILE, *targets)
  }

  fun deps(kind: DependencyLabelKind, vararg targets: WorkspaceTargetKey) {
    deps += targets.map { DependencyLabel(targetKey = it, kind = kind) }
  }

  fun srcs(vararg paths: String, generated: Boolean = false) {
    srcs += sourceLocations(paths, generated)
  }

  internal fun build(): BuildTarget {
    val label = requireNotNull(this.label)

    return TestBuildTarget(
      key = targetKey(label, configurationId),
      kind = TargetKind(kind = kind, languageClasses = setOf(), ruleType = ruleType),
      sources = locations(srcs),
    )
  }
}

private fun targetKey(label: String, configurationId: String?, aspectIds: List<String> = emptyList()): WorkspaceTargetKey {
  return WorkspaceTargetKey(Label.parse(label), WorkspaceConfigurationId.of(configurationId), WorkspaceAspectIds.of(aspectIds))
}

private fun sourceLocations(paths: Array<out String>, generated: Boolean): List<OutputLocation> {
  return paths.map { if (generated) OutputLocation.Output(TEST_OUTPUT_ROOT, it) else OutputLocation.Workspace(it) }
}

private fun locations(paths: Collection<OutputLocation>): OutputLocationCollection {
  return OutputLocationCollectionBuilder.ofLocations(paths.toList())
}

private fun packagePathOf(label: String): String {
  return label.substringAfter("//").substringBefore(':')
}
