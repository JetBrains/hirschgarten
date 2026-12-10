package org.jetbrains.bazel.languages.starlark.highlighting

import com.intellij.lexer.LayeredLexer
import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.StringEscapesTokenTypes
import com.intellij.psi.tree.IElementType
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.languages.starlark.lexer.StarlarkHighlightingLexer
import org.jetbrains.bazel.languages.starlark.lexer.StarlarkStringLiteralLexer
import org.jetbrains.bazel.languages.starlark.parser.generated.StarlarkTokenTypes

@ApiStatus.Internal
object StarlarkSyntaxHighlighter : SyntaxHighlighterBase() {
  private val keys =
    mapOf(
      StarlarkTokenTypes.DEF_KEYWORD to StarlarkHighlightingColors.KEYWORD,
      StarlarkTokenTypes.LAMBDA_KEYWORD to StarlarkHighlightingColors.KEYWORD,
      StarlarkTokenTypes.IF_KEYWORD to StarlarkHighlightingColors.KEYWORD,
      StarlarkTokenTypes.ELIF_KEYWORD to StarlarkHighlightingColors.KEYWORD,
      StarlarkTokenTypes.ELSE_KEYWORD to StarlarkHighlightingColors.KEYWORD,
      StarlarkTokenTypes.FOR_KEYWORD to StarlarkHighlightingColors.KEYWORD,
      StarlarkTokenTypes.IN_KEYWORD to StarlarkHighlightingColors.KEYWORD,
      StarlarkTokenTypes.RETURN_KEYWORD to StarlarkHighlightingColors.KEYWORD,
      StarlarkTokenTypes.BREAK_KEYWORD to StarlarkHighlightingColors.KEYWORD,
      StarlarkTokenTypes.CONTINUE_KEYWORD to StarlarkHighlightingColors.KEYWORD,
      StarlarkTokenTypes.PASS_KEYWORD to StarlarkHighlightingColors.KEYWORD,
      StarlarkTokenTypes.LOAD_KEYWORD to StarlarkHighlightingColors.KEYWORD,
      StarlarkTokenTypes.FROM_KEYWORD to StarlarkHighlightingColors.KEYWORD,
      // boolean operators
      StarlarkTokenTypes.OR_KEYWORD to StarlarkHighlightingColors.KEYWORD,
      StarlarkTokenTypes.AND_KEYWORD to StarlarkHighlightingColors.KEYWORD,
      StarlarkTokenTypes.NOT_KEYWORD to StarlarkHighlightingColors.KEYWORD,
      // code organization
      StarlarkTokenTypes.SEMICOLON to StarlarkHighlightingColors.SEMICOLON,
      StarlarkTokenTypes.COMMA to StarlarkHighlightingColors.COMMA,
      StarlarkTokenTypes.DOT to StarlarkHighlightingColors.DOT,
      StarlarkTokenTypes.LPAR to StarlarkHighlightingColors.PARENTHESES,
      StarlarkTokenTypes.RPAR to StarlarkHighlightingColors.PARENTHESES,
      StarlarkTokenTypes.LBRACE to StarlarkHighlightingColors.BRACKETS,
      StarlarkTokenTypes.RBRACE to StarlarkHighlightingColors.BRACKETS,
      // literals
      StarlarkTokenTypes.INT to StarlarkHighlightingColors.NUMBER,
      StarlarkTokenTypes.FLOAT to StarlarkHighlightingColors.NUMBER,
      StarlarkTokenTypes.STRING to StarlarkHighlightingColors.STRING,
      StarlarkTokenTypes.BYTES to StarlarkHighlightingColors.STRING,
      StringEscapesTokenTypes.VALID_STRING_ESCAPE_TOKEN to StarlarkHighlightingColors.VALID_STRING_ESCAPE,
      StringEscapesTokenTypes.INVALID_CHARACTER_ESCAPE_TOKEN to StarlarkHighlightingColors.INVALID_STRING_ESCAPE,
      StarlarkTokenTypes.NONE_KEYWORD to StarlarkHighlightingColors.KEYWORD,
      StarlarkTokenTypes.TRUE_KEYWORD to StarlarkHighlightingColors.KEYWORD,
      StarlarkTokenTypes.FALSE_KEYWORD to StarlarkHighlightingColors.KEYWORD,
      // random
      StarlarkTokenTypes.IDENTIFIER to StarlarkHighlightingColors.IDENTIFIER,
      StarlarkTokenTypes.COMMENT to StarlarkHighlightingColors.LINE_COMMENT,
    )

  override fun getHighlightingLexer(): Lexer =
    LayeredLexer(StarlarkHighlightingLexer()).apply {
      registerLayer(StarlarkStringLiteralLexer(StarlarkTokenTypes.STRING), StarlarkTokenTypes.STRING)
      registerLayer(StarlarkStringLiteralLexer(StarlarkTokenTypes.BYTES), StarlarkTokenTypes.BYTES)
    }

  override fun getTokenHighlights(tokenType: IElementType): Array<out TextAttributesKey> = pack(keys[tokenType])
}

internal class StarlarkSyntaxHighlighterFactory : SyntaxHighlighterFactory() {
  override fun getSyntaxHighlighter(project: Project?, virtualFile: VirtualFile?): SyntaxHighlighter = StarlarkSyntaxHighlighter
}
