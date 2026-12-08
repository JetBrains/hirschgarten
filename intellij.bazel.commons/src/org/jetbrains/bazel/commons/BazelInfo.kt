package org.jetbrains.bazel.commons

import com.intellij.util.text.SemVer
import org.jetbrains.annotations.ApiStatus
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.isReadable
import kotlin.io.path.readText

@ApiStatus.Internal
interface BazelInfo {
  val execRoot: Path
  val outputBase: Path
  val workspaceRoot: Path
  val bazelBin: Path
  val release: BazelRelease
  val isBzlModEnabled: Boolean
  val isWorkspaceEnabled: Boolean

  /**
   * https://bazel.build/reference/command-line-reference#flag--incompatible_autoload_externally
   * May include rule names and/or provider names.
   */
  val externalAutoloads: List<String>

  /** `true` when plugin should support configurations  */
  val isConfigurationSupportEnabled: Boolean
  val starlarkTypes: StarlarkTypeSemantics

  /** Returns a copy with fixed values, for the workspace snapshot. */
  fun toFullBazelInfo(): FullBazelInfo =
    FullBazelInfo(
      execRoot = execRoot,
      outputBase = outputBase,
      workspaceRoot = workspaceRoot,
      bazelBin = bazelBin,
      release = release,
      isBzlModEnabled = isBzlModEnabled,
      isWorkspaceEnabled = isWorkspaceEnabled,
      externalAutoloads = externalAutoloads,
      isConfigurationSupportEnabled = isConfigurationSupportEnabled,
      starlarkTypes = starlarkTypes,
    )

  companion object {
    val DEFAULT: BazelInfo = FullBazelInfo(
      execRoot = Path("execRoot"),
      outputBase = Path("outputBase"),
      workspaceRoot = Path("workspace"),
      bazelBin = Path("bazel-bin"),
      release = BazelRelease(7),
      isBzlModEnabled = true,
      isWorkspaceEnabled = true,
      externalAutoloads = emptyList(),
    )
  }
}

@ApiStatus.Internal
data class FullBazelInfo(
  override val execRoot: Path,
  override val outputBase: Path,
  override val workspaceRoot: Path,
  override val bazelBin: Path,
  override val release: BazelRelease,
  override val isBzlModEnabled: Boolean,
  override val isWorkspaceEnabled: Boolean,
  /**
   * https://bazel.build/reference/command-line-reference#flag--incompatible_autoload_externally
   * May include rule names and/or provider names.
   */
  override val externalAutoloads: List<String>,

  /** `true` when plugin should support configurations  */
  override val isConfigurationSupportEnabled: Boolean = false,
  override val starlarkTypes: StarlarkTypeSemantics = StarlarkTypeSemantics.default(release),
) : BazelInfo {
  override fun toFullBazelInfo(): FullBazelInfo = this
}

@ApiStatus.Internal
data class BazelRelease(val major: Int, val minor: Int = 0, val patch: Int = 0) {
  companion object {
    fun fromReleaseString(versionString: String): BazelRelease? = VERSION_REGEX.find(versionString)?.toBazelRelease()

    fun fromVersionString(versionString: String): BazelRelease? {
      val parts = versionString.split(".")
      val major = parts.getOrNull(0)?.toIntOrNull() ?: return null
      return BazelRelease(major, parts.getOrNull(1)?.toIntOrNull() ?: 0, parts.getOrNull(2)?.toIntOrNull() ?: 0)
    }

    fun fromBazelVersionFile(workspacePath: Path): BazelRelease? {
      val versionString =
        workspacePath
          .resolve(".bazelversion")
          .takeIf { it.isReadable() }
          ?.readText()
          .orEmpty()
      return BAZEL_VERSION_REGEX.find(versionString)?.toBazelRelease()
    }

    private fun MatchResult.toBazelRelease() =
      BazelRelease(groupValues[1].toInt(), groupValues[2].toInt(), groupValues[3].toIntOrNull() ?: 0)

    private val BAZEL_VERSION_REGEX = """^(\d+)\.(\d+)(?:\.(\d+))?""".toRegex()

    private val VERSION_REGEX = """(?:release )?(\d+)\.(\d+)(?:\.(\d+))?(?=[0-9.]*)""".toRegex()

    val FALLBACK_VERSION: BazelRelease = BazelRelease(7, 5)

    internal val OLDEST_SUPPORTED_MAJOR = 7

    internal val MINIMAL_MINOR_VERSION = mapOf(7 to 5, 8 to 2)
  }

  /**
   * Return a string hinting at the appropriate minimal version to update to, if a deprecated bazel version is used. Returns null if the version is not deprecated.
   */
  fun deprecated(): String? {
    if (major < OLDEST_SUPPORTED_MAJOR) return "Bazel major version $major is deprecated; the oldest supported version is $OLDEST_SUPPORTED_MAJOR.${MINIMAL_MINOR_VERSION[OLDEST_SUPPORTED_MAJOR] ?: 0}."

    if (minor < (MINIMAL_MINOR_VERSION[major]
                 ?: 0)) return "Bazel-$major versions older than $major.${MINIMAL_MINOR_VERSION[major] ?: 0} are unsupported."

    return null
  }
}

@ApiStatus.Internal
fun BazelRelease.toVersionString(): String = "$major.$minor.$patch"

@ApiStatus.Internal
fun BazelRelease?.orFromBazelVersionFile(workspace: Path) = this ?: BazelRelease.fromBazelVersionFile(workspace)

@ApiStatus.Internal
fun BazelRelease?.orFallbackVersion() = this ?: BazelRelease.FALLBACK_VERSION

@ApiStatus.Internal
fun BazelRelease.toSemVer(): SemVer = SemVer("$major.$minor.$patch", major, minor, patch)
