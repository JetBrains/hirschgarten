package org.jetbrains.bazel.languages.starlark.inspection

import org.jetbrains.bazel.languages.starlark.psi.StarlarkAssignment
import org.jetbrains.bazel.languages.starlark.psi.StarlarkAugAssignmentStatement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkCallExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkSubscriptionExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.qualifier
import org.jetbrains.bazel.languages.starlark.psi.ext.simpleName

/** A place that changes a value in place: a mutating method call, an assignment to a subscription, or an augmented assignment. */
internal data class StarlarkMutation(
  val target: StarlarkExpression,
  val problemElement: StarlarkExpression,
  val kind: Kind,
  val methodName: String? = null,
) {
  enum class Kind { METHOD_CALL, SUBSCRIPTION_ASSIGNMENT, AUGMENTED_ASSIGNMENT }

  companion object {
    fun from(element: StarlarkElement): StarlarkMutation? = element.toMutatingCallOrNull() ?: element.toMutatingAssignmentOrNull()
  }
}

private fun StarlarkElement.toMutatingCallOrNull(): StarlarkMutation? {
  val call = this as? StarlarkCallExpression ?: return null
  val calledExpression = call.callee as? StarlarkReferenceExpression ?: return null
  val methodName = calledExpression.name ?: return null
  if (methodName !in StarlarkLiteralValueKind.KNOWN_MUTATING_METHODS) return null

  val target = calledExpression.qualifier?.takeIf { it.simpleName != null } ?: return null
  return StarlarkMutation(target, calledExpression, StarlarkMutation.Kind.METHOD_CALL, methodName)
}

/** A plain assignment mutates a value only through a subscription. An augmented assignment also mutates a bare name. */
private fun StarlarkElement.toMutatingAssignmentOrNull(): StarlarkMutation? {
  val assignment = this as? StarlarkAssignment ?: return null
  val lhs = assignment.leftHandSide
  return when (assignment) {
    is StarlarkAugAssignmentStatement -> {
      val target = lhs.takeIf { it.simpleName != null } ?: lhs.subscriptionReceiver() ?: return null
      StarlarkMutation(target, lhs, StarlarkMutation.Kind.AUGMENTED_ASSIGNMENT)
    }
    else -> StarlarkMutation(lhs.subscriptionReceiver() ?: return null, lhs, StarlarkMutation.Kind.SUBSCRIPTION_ASSIGNMENT)
  }
}

private fun StarlarkExpression.subscriptionReceiver(): StarlarkExpression? {
  val subscription = this as? StarlarkSubscriptionExpression ?: return null
  return subscription.expressionList.firstOrNull()?.takeIf { it.simpleName != null }
}
