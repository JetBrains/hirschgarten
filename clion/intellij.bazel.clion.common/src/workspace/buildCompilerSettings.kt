package org.jetbrains.bazel.clion.workspace

import com.intellij.aspect.lib.OutputGroups
import com.intellij.aspect.lib.readEnvFromFile
import com.jetbrains.cidr.lang.toolchains.CidrToolEnvironment
import com.jetbrains.cidr.lang.workspace.compiler.OCCompilerKind
import kotlinx.coroutines.coroutineScope
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.clion.sync.CcToolchainBuildTarget
import org.jetbrains.bazel.clion.workspace.environment.createToolEnvironment
import org.jetbrains.bazel.sync.workspace.importer.ToolOutputRequests
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import org.jetbrains.bsp.protocol.OutputLocation
import org.jetbrains.bsp.protocol.OutputLocationCollection
import org.jetbrains.bsp.protocol.OutputLocationResolver
import org.jetbrains.bsp.protocol.extractData
import java.io.IOException
import java.nio.file.Path
import java.util.Objects
import kotlin.io.path.exists

private const val PROC_SELF_CWD = "/proc/self/cwd"

// placeholders that the apple_support compiler wrapper replaces
private const val EXECUTION_ROOT_PLACEHOLDER = "__BAZEL_EXECUTION_ROOT__"
private const val EXECUTION_ROOT_CANONICAL_PLACEHOLDER = "__BAZEL_EXECUTION_ROOT_CANONICAL__"
private const val XCODE_DEVELOPER_DIR_PLACEHOLDER = "__BAZEL_XCODE_DEVELOPER_DIR__"
private const val XCODE_SDKROOT_PLACEHOLDER = "__BAZEL_XCODE_SDKROOT__"

data class CcCompilerInfo(
  val cCompiler: Path,
  val cCompilerKind: OCCompilerKind,
  val cppCompiler: Path,
  val cppCompilerKind: OCCompilerKind,
  val cSwitches: List<String>,
  val cppSwitches: List<String>,
  val name: String,
  val environment: Map<String, String>,
  val builtinIncludes: OutputLocationCollection,
  val sysroot: OutputLocation?,
) {
  val toolEnvironment: CidrToolEnvironment by lazy { createToolEnvironment(this) }

  // uses the ids of the compiler kinds, because OCCompilerKind has no hash code that is stable between IDE runs
  override fun hashCode(): Int = Objects.hash(
    cCompiler,
    cCompilerKind.id.toString(),
    cppCompiler,
    cppCompilerKind.id.toString(),
    cSwitches,
    cppSwitches,
    name,
    environment,
    builtinIncludes,
    sysroot,
  )

  // explicit equals(...) is mandatory when explicit hashCode() is present
  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (javaClass != other?.javaClass) return false

    other as CcCompilerInfo

    if (cCompiler != other.cCompiler) return false
    if (cCompilerKind != other.cCompilerKind) return false
    if (cppCompiler != other.cppCompiler) return false
    if (cppCompilerKind != other.cppCompilerKind) return false
    if (cSwitches != other.cSwitches) return false
    if (cppSwitches != other.cppSwitches) return false
    if (name != other.name) return false
    if (environment != other.environment) return false
    if (builtinIncludes != other.builtinIncludes) return false
    if (sysroot != other.sysroot) return false

    return true
  }
}

@ApiStatus.Internal
context(ctx: CcImportContext)
suspend fun requestMissingCompilers(outputRequests: ToolOutputRequests) = coroutineScope {
  for (target in ctx.snapshot.targets.allTargets()) {
    val toolchainInfo = target.extractData<CcToolchainBuildTarget>() ?: continue
    val cCompilePresent = ctx.resolveOutputLocation(toolchainInfo.cCompiler)?.exists() ?: false
    val cppCompilePresent = ctx.resolveOutputLocation(toolchainInfo.cppCompiler)?.exists() ?: false
    if (!(cCompilePresent&&cppCompilePresent)) {
      outputRequests.request(OutputGroups.CC_TOOLS, toolchainInfo.allFiles)
    }
    toolchainInfo.xcodeInfo?.let {
      val xCodeInfoFilePresentOrNotNeeded = ctx.resolveOutputLocation(it)?.exists() ?: true
      if (!xCodeInfoFilePresentOrNotNeeded) {
        outputRequests.request(OutputGroups.CC_TOOLS, listOf(it))
      }
    }
  }
}

@ApiStatus.Internal
context(ctx: CcImportContext)
suspend fun buildCompilerSettings(): Map<WorkspaceTargetKey, CcCompilerInfo> = coroutineScope {
  val result = mutableMapOf<WorkspaceTargetKey, CcCompilerInfo>()

  val compilerResolver = CcCompilerResolver(ctx)
  val executionRootPlaceholders = createExecutionRootPlaceholders()

  for (target in ctx.snapshot.targets.allTargets()) {
    val toolchainInfo = target.extractData<CcToolchainBuildTarget>() ?: continue
    val xcode = mapXcodeIdeInfo(toolchainInfo, ctx.outputResolver)
    val placeholders = executionRootPlaceholders + createXcodePlaceholders(xcode)

    val environment = createEnvironment(
      toolchainInfo.cEnvironment,
      toolchainInfo.cppEnvironment,
      createXcodeEnvironment(xcode)
    )

    val toolEnvironment = createToolEnvironment(environment)

    val cCompiler = compilerResolver.resolve(toolchainInfo.cCompiler, toolEnvironment) ?: continue
    val cppCompiler = compilerResolver.resolve(toolchainInfo.cppCompiler, toolEnvironment) ?: continue

    val compilerInfo = CcCompilerInfo(
      cCompiler = cCompiler.path,
      cppCompiler = cppCompiler.path,
      cCompilerKind = cCompiler.kind,
      cppCompilerKind = cppCompiler.kind,
      cSwitches = expandPlaceholders(toolchainInfo.cOption.asList(), placeholders),
      cppSwitches = expandPlaceholders(toolchainInfo.cppOption.asList(), placeholders),
      name = toolchainInfo.compilerName,
      environment = environment,
      builtinIncludes = toolchainInfo.builtInIncludeDirectories,
      sysroot = toolchainInfo.sysroot,
    )

    result[target.key] = compilerInfo
  }

  compilerResolver.reportProblems()

  result
}

context(ctx: CcImportContext)
private fun createEnvironment(vararg environments: Map<String, String>): Map<String, String> {
  val merged = mutableMapOf<String, String>()
  for (environment in environments) {
    for ((key, value) in environment.entries) {
      merged[key] = resolveProcSelfCwd(value)
    }
  }

  return merged
}

context(ctx: CcImportContext)
private fun resolveProcSelfCwd(value: String): String {
  if (!value.startsWith(PROC_SELF_CWD)) return value

  val resolved = ctx.resolveExecutionRootPath(value) ?: return value
  return resolved.toString()
}

private fun createXcodeEnvironment(info: CcToolchainBuildTarget.XcodeInfo?): Map<String, String> {
  if (info == null) return emptyMap()

  return mapOf(
    "DEVELOPER_DIR" to info.developerDir,
    "SDKROOT" to info.sdkRoot,
  )
}

context(ctx: CcImportContext)
private fun createExecutionRootPlaceholders(): Map<String, String> {
  val canonical = try {
    ctx.execroot.toRealPath()
  }
  catch (_: IOException) {
    ctx.execroot
  }

  return mapOf(
    EXECUTION_ROOT_PLACEHOLDER to ctx.execroot.toString(),
    EXECUTION_ROOT_CANONICAL_PLACEHOLDER to canonical.toString(),
  )
}

private fun createXcodePlaceholders(info: CcToolchainBuildTarget.XcodeInfo?): Map<String, String> {
  if (info == null) return emptyMap()

  return mapOf(
    XCODE_DEVELOPER_DIR_PLACEHOLDER to info.developerDir,
    XCODE_SDKROOT_PLACEHOLDER to info.sdkRoot,
  )
}

/** Replaces each placeholder in the options. A placeholder can be a part of an option. */
private fun expandPlaceholders(options: List<String>, placeholders: Map<String, String>): List<String> {
  return options.map { option ->
    placeholders.entries.fold(option) { result, (placeholder, value) -> result.replace(placeholder, value) }
  }
}

@ApiStatus.Internal
fun mapXcodeIdeInfo(
  info:  CcToolchainBuildTarget,
  resolver: OutputLocationResolver,
): CcToolchainBuildTarget.XcodeInfo? {
  if (info.xcodeInfo == null) return null

  val path = resolver.resolve(info.xcodeInfo) ?: return null
  val environment = readEnvFromFile(path) ?: return null

  return CcToolchainBuildTarget.XcodeInfo(
    developerDir = environment["DEVELOPER_DIR"] ?: "",
    sdkRoot = environment["SDKROOT"] ?: "",
    xcodeVersion = environment["XCODE_VERSION_OVERRIDE"] ?: "",
  )
}
