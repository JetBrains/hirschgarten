package org.jetbrains.bazel.clion.workspace

import com.intellij.openapi.project.Project
import com.jetbrains.cidr.lang.OCLanguageKind
import com.jetbrains.cidr.lang.workspace.compiler.OCCompilerKind
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.clion.sync.CcBuildTarget
import org.jetbrains.bazel.clion.sync.CcToolchainBuildTarget
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceSnapshot
import org.jetbrains.bazel.sync.workspace.snapshot.WorkspaceTargetKey
import org.jetbrains.bsp.protocol.BuildTarget
import org.jetbrains.bsp.protocol.OutputLocation
import org.jetbrains.bsp.protocol.OutputLocationCollection
import org.jetbrains.bsp.protocol.extractData
import java.nio.file.Path

@ApiStatus.Internal
object CcTargetUtils {

  fun getImplicitIncludes(target: BuildTarget, kind: OCCompilerKind, language: OCLanguageKind): List<String> {
    val cc = target.extractData<CcBuildTarget>() ?: return emptyList()
    return CcImplicitIncludes.collect(cc, kind, language)
  }

  fun toResolveEquivalenceClass(
    target: BuildTarget,
    compilerInfo: CcCompilerInfo,
  ): CcResolveConfiguration.EquivalenceClass? {
    val info = target.extractData<CcBuildTarget>() ?: return null
    val rule = info.ruleContext
    return CcResolveConfiguration.EquivalenceClass(
      configuration = target.key.configuration,
      compilerSettings = compilerInfo,
      copts = rule?.copts?.asList().orEmpty(),
      conlyopts = rule?.conlyopts?.asList().orEmpty(),
      cxxopts = rule?.cxxopts?.asList().orEmpty(),
      transitiveIncludes = info.compilationContext.includes,
      transitiveQuoteIncludes = info.compilationContext.quoteIncludes,
      transitiveSystemIncludes = info.compilationContext.systemIncludes,
      transitiveDefines = info.compilationContext.defines.asList(),
    )
  }

  /**
   * Resolves the implicit includes of [toolchainOptions] and of the target options in the search order of GCC and Clang.
   * [resolve] gives the path of an output location. Do not call this function on the EDT.
   */
  fun resolveImplicitIncludes(
    target: BuildTarget,
    kind: OCCompilerKind,
    language: OCLanguageKind,
    builtinIncludes: OutputLocationCollection = OutputLocationCollection.EMPTY,
    toolchainOptions: List<String> = emptyList(),
    resolve: (OutputLocation) -> Path?,
  ): List<Path> {
    val cc = target.extractData<CcBuildTarget>() ?: return emptyList()
    return CcImplicitIncludes.resolve(cc, kind, language, builtinIncludes, toolchainOptions, resolve)
  }

  fun findToolchainKey(snapshot: WorkspaceSnapshot, target: BuildTarget): WorkspaceTargetKey? {
    val toolchains = target.dependencies
      .map { it.targetKey }
      .filter { snapshot.targets.findTargetData(it, CcToolchainBuildTarget::class.java) != null }
      .toSet()

    return findTargetToolchain(target, toolchains).singleOrNull()
  }

  /** Returns the toolchain of a CC target, or null if the toolchain is ambiguous or not found. */
  fun findToolchain(snapshot: WorkspaceSnapshot, target: BuildTarget): BuildTarget? {
    return findToolchainKey(snapshot, target)?.let { snapshot.targets.findTargetByKey(it) }
  }

  /** Returns the compiler of a CC target, or null if the toolchain or its compiler is unknown. */
  fun findCompiler(project: Project, snapshot: WorkspaceSnapshot, target: BuildTarget): CcCompilerInfo? {
    return findToolchainKey(snapshot, target)?.let { CcCompilerInfoService.getInstance(project).get(it) }
  }
}
