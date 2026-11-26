package org.jetbrains.bazel.commons

import org.jetbrains.annotations.ApiStatus
import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.contract

/** The type flags of the Starlark semantics of a workspace. Bazel 8 and older have no type syntax. */
@ApiStatus.Internal
data class StarlarkTypeSemantics(
  val isTypeSyntaxEnabled: Boolean,
  val typesAllowedPaths: List<String>,
  val isStaticTypeCheckingEnabled: Boolean,
  val isDynamicTypeCheckingEnabled: Boolean,
) {
  companion object {

    private const val FIRST_TYPED_MAJOR = 9

    private val disabled: StarlarkTypeSemantics = StarlarkTypeSemantics(
      isTypeSyntaxEnabled = false,
      typesAllowedPaths = emptyList(),
      isStaticTypeCheckingEnabled = false,
      isDynamicTypeCheckingEnabled = false,
    )

    private val default = disabled.copy(isTypeSyntaxEnabled = true)

    /** A `null` release means that the Bazel version is unknown. Then the type syntax is allowed. */
    fun default(release: BazelRelease?): StarlarkTypeSemantics = when {
      isDisabled(release) -> disabled
      else -> default
    }

    @OptIn(ExperimentalContracts::class)
    fun isDisabled(release: BazelRelease?): Boolean {
      contract { returns(true) implies (release != null) }
      return release != null && release.major < FIRST_TYPED_MAJOR
    }
  }
}
