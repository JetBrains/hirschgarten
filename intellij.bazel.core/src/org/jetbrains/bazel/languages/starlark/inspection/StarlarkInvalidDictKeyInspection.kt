package org.jetbrains.bazel.languages.starlark.inspection

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import com.intellij.psi.util.elementType
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.languages.starlark.StarlarkFileType
import org.jetbrains.bazel.languages.starlark.parser.generated.StarlarkTokenTypes
import org.jetbrains.bazel.languages.starlark.psi.StarlarkDictLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkElementVisitor
import org.jetbrains.bazel.languages.starlark.psi.StarlarkExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFalseLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFloatLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkIntegerLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkKeyValueExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkListLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkNoneLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkPrefixExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkStringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTrueLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkTupleExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.decodedValue
import org.jetbrains.bazel.languages.starlark.psi.ext.unwrapParentheses
import java.math.BigDecimal
import java.math.BigInteger

@ApiStatus.Internal
class StarlarkInvalidDictKeyInspection : LocalInspectionTool() {
  override fun isAvailableForFile(file: PsiFile): Boolean = file.fileType is StarlarkFileType

  override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor = InvalidDictKeyVisitor(holder)

  private class InvalidDictKeyVisitor(private val holder: ProblemsHolder) : StarlarkElementVisitor() {
    override fun visitKeyValueExpression(node: StarlarkKeyValueExpression) {
      val key = node.key
      if (isUnhashableLiteral(key)) {
        holder.registerProblem(
          key,
          StarlarkBundle.message("inspection.description.dict.key.not.hashable")
        )
      }
    }

    override fun visitDictLiteralExpression(node: StarlarkDictLiteralExpression) {
      val seenKeys = mutableListOf<StaticDictKey>()
      for (keyValue in node.keyValueExpressionList) {
        val key = keyValue.key
        val staticKey = staticDictKey(key) ?: continue
        if (seenKeys.any { it.isSameKey(staticKey) }) {
          holder.registerProblem(
            key,
            StarlarkBundle.message("inspection.description.dict.key.duplicate"),
          )
        } else {
          seenKeys.add(staticKey)
        }
      }
    }

    private fun isUnhashableLiteral(element: StarlarkExpression): Boolean =
      when (val expression = element.unwrapParentheses()) {
        is StarlarkListLiteralExpression,
        is StarlarkDictLiteralExpression -> true
        is StarlarkTupleExpression -> expression.elements.any(::isUnhashableLiteral)
        else -> false
      }

    private fun staticDictKey(element: StarlarkExpression): StaticDictKey? =
      when (val expression = element.unwrapParentheses()) {
        is StarlarkStringLiteralExpression -> expression.decodedValue?.let(StaticDictKey::StringKey)
        is StarlarkIntegerLiteralExpression -> parseIntegerNumberLiteral(expression.text)?.let(StaticDictKey::NumberKey)
        is StarlarkFloatLiteralExpression -> parseFloatNumberLiteral(expression.text)?.let(StaticDictKey::NumberKey)
        is StarlarkTrueLiteralExpression -> StaticDictKey.BooleanKey(true)
        is StarlarkFalseLiteralExpression -> StaticDictKey.BooleanKey(false)
        is StarlarkNoneLiteralExpression -> StaticDictKey.NoneKey
        is StarlarkPrefixExpression -> staticPrefixedNumberKey(expression)
        is StarlarkTupleExpression -> staticTupleKey(expression)
        else -> null
      }

    private fun parseIntegerNumberLiteral(text: String): Number? =
      runCatching {
        val value = text.lowercase()
        val integer = when {
          value.startsWith("0x") -> BigInteger(value.removePrefix("0x"), 16)
          value.startsWith("0o") -> BigInteger(value.removePrefix("0o"), 8)
          else -> BigInteger(value, 10)
        }
        Number.Integer(integer)
      }.getOrNull()

    private fun parseFloatNumberLiteral(text: String): Number? =
      runCatching {
        Number.Float(text.lowercase().toDouble())
      }.getOrNull()

    private fun staticPrefixedNumberKey(expression: StarlarkPrefixExpression): StaticDictKey? {
      val negate = when (expression.operator.elementType) {
        StarlarkTokenTypes.PLUS -> false
        StarlarkTokenTypes.MINUS -> true
        else -> return null
      }
      val operand = expression.expression ?: return null
      val key = staticDictKey(operand) as? StaticDictKey.NumberKey ?: return null

      val value = if (negate) key.value.negate() else key.value
      return StaticDictKey.NumberKey(value)
    }

    private fun staticTupleKey(tuple: StarlarkTupleExpression): StaticDictKey? {
      val keys = mutableListOf<StaticDictKey>()
      for (element in tuple.elements) {
        keys.add(staticDictKey(element) ?: return null)
      }
      return StaticDictKey.Tuple(keys)
    }
  }

  private sealed interface StaticDictKey {
    fun isSameKey(other: StaticDictKey): Boolean

    data class StringKey(val value: String) : StaticDictKey {
      override fun isSameKey(other: StaticDictKey): Boolean = other is StringKey && value == other.value
    }

    data class NumberKey(val value: Number) : StaticDictKey {
      override fun isSameKey(other: StaticDictKey): Boolean = other is NumberKey && value.isSameNumber(other.value)
    }

    data class BooleanKey(val value: Boolean) : StaticDictKey {
      override fun isSameKey(other: StaticDictKey): Boolean = other is BooleanKey && value == other.value
    }

    data object NoneKey : StaticDictKey {
      override fun isSameKey(other: StaticDictKey): Boolean = other is NoneKey
    }

    data class Tuple(val elements: List<StaticDictKey>) : StaticDictKey {
      override fun isSameKey(other: StaticDictKey): Boolean =
        other is Tuple &&
        elements.size == other.elements.size &&
        elements.zip(other.elements).all { (left, right) -> left.isSameKey(right) }
    }
  }

  private sealed interface Number {
    fun negate(): Number
    fun isSameNumber(other: Number): Boolean

    data class Integer(val value: BigInteger) : Number {
      override fun negate(): Number = Integer(value.negate())
      override fun isSameNumber(other: Number): Boolean =
        when (other) {
          is Integer -> value == other.value
          is Float -> other.value.toExactIntegerOrNull() == value
        }
    }

    data class Float(val value: Double) : Number {
      override fun negate(): Number = Float(-value)
      override fun isSameNumber(other: Number): Boolean =
        when (other) {
          is Integer -> value.toExactIntegerOrNull() == other.value
          is Float -> value == other.value
        }
    }

    companion object {
      private fun Double.toExactIntegerOrNull(): BigInteger? =
        runCatching {
          if (!isFinite()) return null
          BigDecimal(this).toBigIntegerExact()
        }.getOrNull()
    }
  }
}
