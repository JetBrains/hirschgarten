package org.jetbrains.bazel.clion.workspace

import com.jetbrains.cidr.lang.CLanguageKind
import com.jetbrains.cidr.lang.OCLanguageKind
import com.jetbrains.cidr.lang.workspace.compiler.OCCompilerKind
import org.jetbrains.bazel.clion.sync.CcBuildTarget
import org.jetbrains.bazel.clion.workspace.copts.CoptsForwarder
import org.jetbrains.bazel.clion.workspace.copts.CoptsPath
import org.jetbrains.bazel.clion.workspace.copts.CoptsSink
import org.jetbrains.bazel.clion.workspace.copts.applyCopts
import org.jetbrains.bsp.protocol.OutputLocation
import org.jetbrains.bsp.protocol.OutputLocationCollection
import org.jetbrains.bsp.protocol.OutputLocationParserWithoutHardlink
import java.nio.file.InvalidPathException
import java.nio.file.Path
import kotlin.io.path.isRegularFile

internal object CcImplicitIncludes {
  fun collect(target: CcBuildTarget, kind: OCCompilerKind, language: OCLanguageKind): List<String> =
    collectOptions(target, kind, language, emptyList())?.implicitIncludes.orEmpty()

  /**
   * Searches the execution root, then the paths of each class in the order of the Bazel command line.
   * A missing header resolves against the execution root because a build can generate it later.
   */
  fun resolve(
    target: CcBuildTarget,
    kind: OCCompilerKind,
    language: OCLanguageKind,
    builtinIncludes: OutputLocationCollection,
    toolchainOptions: List<String> = emptyList(),
    resolve: (OutputLocation) -> Path?,
  ): List<Path> {
    val options = collectOptions(target, kind, language, toolchainOptions) ?: return emptyList()
    if (options.implicitIncludes.isEmpty()) return emptyList()

    val compilationContext = target.compilationContext
    val searchDirectories = sequence {
      yieldAll(compilationContext.quoteIncludes.getOutputLocations())
      yieldAll(options.paths(CoptsPath.QUOTE_INCLUDE))
      yieldAll(compilationContext.includes.getOutputLocations())
      yieldAll(options.paths(CoptsPath.INCLUDE))
      yieldAll(compilationContext.systemIncludes.getOutputLocations())
      yieldAll(options.paths(CoptsPath.SYSTEM_INCLUDE))
      yieldAll(builtinIncludes.getOutputLocations())
    }.mapNotNull { resolve(it) }.distinct()

    return options.implicitIncludes.mapNotNull { resolveInclude(it, searchDirectories, resolve) }
  }

  private fun collectOptions(
    target: CcBuildTarget,
    kind: OCCompilerKind,
    language: OCLanguageKind,
    toolchainOptions: List<String>,
  ): CoptsOptions? {
    val rule = target.ruleContext
    val languageOptions = when (language) {
      CLanguageKind.C -> rule?.conlyopts?.asList().orEmpty()
      CLanguageKind.CPP -> rule?.cxxopts?.asList().orEmpty()
      else -> return null
    }

    val collector = ImplicitIncludeCollector()
    collector.applyCopts(kind, toolchainOptions)
    collector.applyCopts(kind, rule?.copts?.asList().orEmpty())
    collector.applyCopts(kind, languageOptions)
    return CoptsOptions(collector.implicitIncludes, collector.includePaths, collector.sysroot)
  }

  private data class CoptsOptions(
    val implicitIncludes: List<String>,
    val includePaths: List<IncludePath>,
    val sysroot: String?,
  ) {
    fun paths(option: CoptsPath): Sequence<OutputLocation> = includePaths.asSequence()
      .filter { it.option == option }
      .mapNotNull { includePath ->
        val path = if (includePath.executionRootRelative) {
          includePath.value
        } else {
          val root = sysroot ?: return@mapNotNull null
          "${root.trimEnd('/')}/${includePath.value.removePrefix("=").trimStart('/')}"
        }
        OutputLocationParserWithoutHardlink.parseExecrootPath(path)
      }
  }

  private data class IncludePath(val option: CoptsPath, val value: String, val executionRootRelative: Boolean)

  private fun resolveInclude(
    include: String,
    searchDirectories: Sequence<Path>,
    resolve: (OutputLocation) -> Path?,
  ): Path? {
    val workingDirectoryFile = resolve(OutputLocationParserWithoutHardlink.parseExecrootPath(include))
    if (workingDirectoryFile?.isRegularFile() == true) return workingDirectoryFile

    val relative = try { Path.of(include) } catch (_: InvalidPathException) { return workingDirectoryFile }
    if (relative.isAbsolute) return workingDirectoryFile

    val found = searchDirectories.firstNotNullOfOrNull { directory -> directory.resolve(relative).takeIf { it.isRegularFile() } }
    return found ?: workingDirectoryFile
  }

  private class ImplicitIncludeCollector : CoptsSink {
    val implicitIncludes = mutableListOf<String>()
    val includePaths = mutableListOf<IncludePath>()
    val sysroot: String? get() = headerSysroot ?: generalSysroot
    private var generalSysroot: String? = null
    private var headerSysroot: String? = null

    override fun withPath(option: CoptsPath, path: String, executionRootRelative: Boolean) {
      if (option == CoptsPath.SYSROOT) {
        generalSysroot = path
      } else {
        includePaths.add(IncludePath(option, path, executionRootRelative))
      }
    }

    override fun withHeaderSysroot(path: String) {
      headerSysroot = path
    }

    override fun withImplicitInclude(file: String) {
      implicitIncludes.add(file)
    }

    override fun forward(forwarder: CoptsForwarder, flag: String): CoptsSink? = if (forwarder.reachesPreprocessor) this else null
  }
}
