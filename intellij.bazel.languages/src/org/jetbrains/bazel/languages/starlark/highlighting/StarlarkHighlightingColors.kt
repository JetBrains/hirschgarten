package org.jetbrains.bazel.languages.starlark.highlighting

import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.openapi.editor.colors.TextAttributesKey.createTextAttributesKey
import org.jetbrains.annotations.ApiStatus

@ApiStatus.Internal
object StarlarkHighlightingColors {
  val KEYWORD = createTextAttributesKey("STARLARK_KEYWORD", DefaultLanguageHighlighterColors.KEYWORD)
  val STRING = createTextAttributesKey("STARLARK_STRING", DefaultLanguageHighlighterColors.STRING)
  val VALID_STRING_ESCAPE =
    createTextAttributesKey("STARLARK_VALID_STRING_ESCAPE", DefaultLanguageHighlighterColors.VALID_STRING_ESCAPE)
  val INVALID_STRING_ESCAPE =
    createTextAttributesKey("STARLARK_INVALID_STRING_ESCAPE", DefaultLanguageHighlighterColors.INVALID_STRING_ESCAPE)
  val NUMBER = createTextAttributesKey("STARLARK_NUMBER", DefaultLanguageHighlighterColors.NUMBER)
  val LINE_COMMENT = createTextAttributesKey("STARLARK_COMMENT", DefaultLanguageHighlighterColors.LINE_COMMENT)
  val SEMICOLON = createTextAttributesKey("STARLARK_SEMICOLON", DefaultLanguageHighlighterColors.SEMICOLON)
  val COMMA = createTextAttributesKey("STARLARK_COMMA", DefaultLanguageHighlighterColors.COMMA)
  val DOT = createTextAttributesKey("STARLARK_DOT", DefaultLanguageHighlighterColors.DOT)
  val PARENTHESES = createTextAttributesKey("STARLARK_PARENTHESES", DefaultLanguageHighlighterColors.PARENTHESES)
  val BRACKETS = createTextAttributesKey("STARLARK_BRACKETS", DefaultLanguageHighlighterColors.BRACKETS)
  val IDENTIFIER = createTextAttributesKey("STARLARK_IDENTIFIER", DefaultLanguageHighlighterColors.IDENTIFIER)
  val FUNCTION_DECLARATION =
    createTextAttributesKey("STARLARK_FUNCTION_DECLARATION", DefaultLanguageHighlighterColors.FUNCTION_DECLARATION)
  val NAMED_ARGUMENT = createTextAttributesKey("STARLARK_NAMED_ARGUMENT")

  // The platform color schemes define this key in every IDE. Kotlin also uses it as the fallback for type parameters.
  private val TYPE_PARAMETER_NAME = createTextAttributesKey("TYPE_PARAMETER_NAME_ATTRIBUTES", DefaultLanguageHighlighterColors.PARAMETER)
  val TYPE_PARAMETER = createTextAttributesKey("STARLARK_TYPE_PARAMETER", TYPE_PARAMETER_NAME)
}
