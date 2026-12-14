package org.jetbrains.bazel.label

import com.google.devtools.intellij.ideinfo.IntellijIdeInfo
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.label.Label.Companion.synthetic
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.Path

private const val SYNTHETIC_TAG = "[synthetic]"
private const val WILDCARD = "*"
private const val ALL_TARGETS = "all-targets"
private const val ALL = "all"
private const val PATH_SEGMENT_SEPARATOR = "/"
private const val ALL_PACKAGES_BENEATH = "..."

/**
 * See https://bazel.build/run/build#specifying-build-targets
 */
sealed interface TargetType

data class SingleTarget(val targetName: String) : TargetType {
  override fun toString(): String = targetName
}

/**
 * Either :* or :all-targets (meaning all rules and files)
 */
@ApiStatus.Internal
data object AllRuleTargetsAndFiles : TargetType {
  override fun toString(): String = "*"
}

/**
 * All rule targets in the given package (excluding files)
 */
@ApiStatus.Internal
data object AllRuleTargets : TargetType {
  override fun toString(): String = "all"
}

/**
 * Label `//src/Hello.java` can mean different things:
 * - target `Hello.java` in the package `src` (same as `//src:Hello.java`)
 * - target `Hello.java` in the package `src/Hello.java` (same as `//src/Hello.java:Hello.java`)
 * - file `src/Hello.java` in the root package (same as `//:src/Hello.java`)
 *
 * Unfortunately the meaning depends on the package structure (i.e. which of the folders `src` and `src/Hello.java` exist and whether
 * there are BUILD files in them).
 *
 * Bazel docs say:
 * > Bazel allows a slash to be used instead of the colon required by the label syntax;
 * > this is often convenient when using Bash filename expansion. For example, foo/bar/wiz is equivalent to
 * > //foo/bar:wiz (if there is a package foo/bar) or to //foo:bar/wiz (if there is a package foo).
 */
@ApiStatus.Internal
data object AmbiguousEmptyTarget : TargetType {
  override fun toString(): String = ""
}

sealed interface PackageType {
  val pathSegments: List<String>
}

@ApiStatus.Internal
fun PackageType.toPath(): Path = Path(pathSegments.joinToString(PATH_SEGMENT_SEPARATOR))

@ApiStatus.Internal
data class Package(override val pathSegments: List<String>) : PackageType {
  override fun toString(): String = pathSegments.joinToString(PATH_SEGMENT_SEPARATOR)

  fun parent(): Package = Package(pathSegments.dropLast(1))
  fun name(): String = pathSegments.lastOrNull() ?: ""
}

@ApiStatus.Internal
data class AllPackagesBeneath(override val pathSegments: List<String>) : PackageType {
  override fun toString(): String =
    if (pathSegments.isEmpty()) {
      ALL_PACKAGES_BENEATH
    } else {
      pathSegments.joinToString(PATH_SEGMENT_SEPARATOR, postfix = PATH_SEGMENT_SEPARATOR + ALL_PACKAGES_BENEATH)
    }
}

sealed interface RepoType {
  val repoName: String
}

/**
 * Targets in the main workspace are special-cased because they can be referred to
 * using both syntaxes and there's no need to use a repository mapping to resolve the label.
 */
@ApiStatus.Internal
data object Main : RepoType {
  override val repoName: String = ""

  override fun toString(): String = "@"
}

/**
 * See https://bazel.build/external/overview#canonical-repo-name
 */
@ConsistentCopyVisibility
@ApiStatus.Internal
data class Canonical internal constructor(override val repoName: String) : RepoType {
  init {
    require(repoName.isNotEmpty())
  }

  override fun toString(): String = "@@$repoName"

  companion object {
    fun createCanonicalOrMain(repoName: String): RepoType = if (repoName.isEmpty()) Main else Canonical(repoName)
  }
}

/**
 * See https://bazel.build/external/overview#apparent-repo-name
 */
@ApiStatus.Internal
data class Apparent(override val repoName: String) : RepoType {
  override fun toString(): String = "@$repoName"
}

data class ResolvedLabel(
  val repo: RepoType,
  override val packagePath: PackageType,
  override val target: TargetType,
) : Label {
  val repoName: String get() = repo.repoName

  override fun toString(): String = "$repo//${joinPackagePathAndTarget(packagePath, target)}"
}

/**
 * Synthetic label is a label of a target which is not present in the Bazel target graph.
 */
@ApiStatus.Internal
data class SyntheticLabel(override val target: TargetType) : Label {
  override val packagePath: PackageType = Package(emptyList())

  override fun toString(): String = "$target$SYNTHETIC_TAG"
}

@ApiStatus.Internal
data class RelativeLabel(override val packagePath: PackageType, override val target: TargetType) : Label {
  override fun toString(): String = joinPackagePathAndTarget(packagePath, target)

  fun resolve(base: ResolvedLabel): ResolvedLabel {
    val repo = base.repo
    val mergedPath = base.packagePath.pathSegments + this.packagePath.pathSegments
    val packagePath =
      when (base.packagePath) {
        is Package ->
          when (this.packagePath) {
            is Package -> Package(mergedPath)
            is AllPackagesBeneath -> AllPackagesBeneath(mergedPath)
          }
        is AllPackagesBeneath -> error("Cannot resolve a relative label with respect to a wildcard package")
      }
    val target = this.target
    return ResolvedLabel(repo, packagePath, target)
  }
}

/**
 * Represents a Bazel label.
 * See https://bazel.build/concepts/labels
 */
sealed interface Label : Comparable<Label> {
  val packagePath: PackageType
  val target: TargetType

  val targetName: String get() =
    when (target) {
      is AmbiguousEmptyTarget ->
        when (packagePath) {
          is Package -> (packagePath as Package).name()
          is AllPackagesBeneath -> ALL_PACKAGES_BENEATH
        }
      else -> target.toString()
    }

  val isMainWorkspace: Boolean
    get() = (this as? ResolvedLabel)?.repo is Main || this is SyntheticLabel

  val isRelative: Boolean
    get() = this is RelativeLabel

  val isSynthetic: Boolean
    get() = this is SyntheticLabel

  val isWildcard: Boolean
    get() = target is AllRuleTargetsAndFiles || target is AllRuleTargets || packagePath is AllPackagesBeneath

  val isRecursive: Boolean
    get() = packagePath is AllPackagesBeneath

  val isApparent: Boolean
    get() = (this as? ResolvedLabel)?.repo is Apparent

  override fun compareTo(other: Label): Int = toString().compareTo(other.toString())

  companion object {
    @ApiStatus.Internal
    fun synthetic(targetName: String): Label = SyntheticLabel(SingleTarget(targetName.removeSuffix(SYNTHETIC_TAG)))

    @Volatile
    private var parser = LabelParser()

    @ApiStatus.Internal
    fun cleanInternCache() {
      parser = LabelParser()
    }

    fun parse(value: String): Label {
      return parser.parse(value)
    }

    fun parseOrNull(value: String?): Label? =
      try {
        value?.let { parse(it) }
      } catch (_: Exception) {
        null
      }
  }
}

@ApiStatus.Internal
class LabelParser {
  private val partsIntern = ConcurrentHashMap<String, String>()
  private val labelIntern = ConcurrentHashMap<String, Label>()

  /**
   * Holds no lock while it parses, so concurrent callers do not wait for each other.
   * Concurrent callers can parse the same value twice, but all of them get the first stored label.
   */
  fun parse(value: String): Label {
    labelIntern[value]?.let { return it }
    val label = parseImpl(value)
    return labelIntern.putIfAbsent(value, label) ?: label
  }

  private fun parseImpl(value: String): Label {
    if (value.endsWith(SYNTHETIC_TAG)) return synthetic(value)
    val normalized = value.trim().trimStart('@')
    val repoName = normalized.substringBefore("//", "")
    val pathAndName = normalized.substringAfter("//")
    val packagePath = pathAndName.substringBefore(":")

    // Package names are allowed to have spaces, but target names are not: https://bazel.build/concepts/labels
    val targetName = pathAndName.substringAfter(":", packagePath.substringAfterLast(PATH_SEGMENT_SEPARATOR))
    if (targetName.contains(" ")) throw IllegalArgumentException("Label \"$normalized\" is not allowed to have whitespaces in target name")

    val packageSegments = packagePath.split(PATH_SEGMENT_SEPARATOR).mapNotNull { if (it.isEmpty()) null else it.intern() }
    val packageType =
      if (packageSegments.lastOrNull() == ALL_PACKAGES_BENEATH) {
        AllPackagesBeneath(packageSegments.dropLast(1))
      } else {
        Package(packageSegments)
      }

    val target =
      when {
        targetName == WILDCARD -> AllRuleTargetsAndFiles
        targetName == ALL_TARGETS -> AllRuleTargetsAndFiles
        targetName == ALL -> AllRuleTargets
        targetName == ALL_PACKAGES_BENEATH -> AllRuleTargets // Special case for //...:...
        pathAndName.contains(":") -> SingleTarget(targetName)
        else -> AmbiguousEmptyTarget
      }

    if (packageType is AllPackagesBeneath && target is SingleTarget) {
      throw IllegalArgumentException("Cannot have a single target in a wildcard package")
    }

    if (!value.contains("//")) {
      return RelativeLabel(packageType, target)
    }

    val repo =
      when {
        repoName.isEmpty() -> Main
        value.startsWith("@@") -> Canonical(repoName.intern())
        else -> Apparent(repoName.intern())
      }

    return ResolvedLabel(repo, packageType, target)
  }

  private fun String.intern(): String = partsIntern.putIfAbsent(this, this) ?: this
}

@ApiStatus.Internal
fun Label.asRelative(): RelativeLabel? = this as? RelativeLabel

@ApiStatus.Internal
fun Label.assumeResolved(): ResolvedLabel =
  when (this) {
    is ResolvedLabel -> this
    is SyntheticLabel -> error("Cannot resolve synthetic label $this")
    is RelativeLabel -> this.resolve(ResolvedLabel(Main, Package(emptyList()), SingleTarget("")))
  }

private fun joinPackagePathAndTarget(packagePath: PackageType, target: TargetType) =
  when (target) {
    is AmbiguousEmptyTarget -> packagePath.toString()
    else -> "$packagePath:$target"
  }

@ApiStatus.Internal
fun IntellijIdeInfo.TargetIdeInfo.label(): Label = Label.parse(this.key.label)

@ApiStatus.Internal
fun IntellijIdeInfo.Dependency.label(): Label = Label.parse(this.target.label)
