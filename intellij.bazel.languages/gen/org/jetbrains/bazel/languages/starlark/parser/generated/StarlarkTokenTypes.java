// This is a generated file. Not intended for manual editing.
package org.jetbrains.bazel.languages.starlark.parser.generated;

import com.intellij.psi.tree.IElementType;
import com.intellij.psi.PsiElement;
import com.intellij.lang.ASTNode;
import org.jetbrains.bazel.languages.starlark.elements.StarlarkElementType;
import org.jetbrains.bazel.languages.starlark.elements.StarlarkTokenType;
import org.jetbrains.bazel.languages.starlark.psi.impl.*;

public interface StarlarkTokenTypes {

  IElementType ARGUMENT_LIST = new StarlarkElementType("ARGUMENT_LIST");
  IElementType ASSIGNMENT_STATEMENT = new StarlarkElementType("ASSIGNMENT_STATEMENT");
  IElementType AUG_ASSIGNMENT_STATEMENT = new StarlarkElementType("AUG_ASSIGNMENT_STATEMENT");
  IElementType BINARY_EXPRESSION = new StarlarkElementType("BINARY_EXPRESSION");
  IElementType BREAK_STATEMENT = new StarlarkElementType("BREAK_STATEMENT");
  IElementType CALL_EXPRESSION = new StarlarkElementType("CALL_EXPRESSION");
  IElementType CONDITIONAL_EXPRESSION = new StarlarkElementType("CONDITIONAL_EXPRESSION");
  IElementType CONTINUE_STATEMENT = new StarlarkElementType("CONTINUE_STATEMENT");
  IElementType DICT_COMP_EXPRESSION = new StarlarkElementType("DICT_COMP_EXPRESSION");
  IElementType DICT_LITERAL_EXPRESSION = new StarlarkElementType("DICT_LITERAL_EXPRESSION");
  IElementType DOUBLE_STAR_EXPRESSION = new StarlarkElementType("DOUBLE_STAR_EXPRESSION");
  IElementType ELLIPSIS_EXPRESSION = new StarlarkElementType("ELLIPSIS_EXPRESSION");
  IElementType EXPRESSION_STATEMENT = new StarlarkElementType("EXPRESSION_STATEMENT");
  IElementType FALSE_LITERAL_EXPRESSION = new StarlarkElementType("FALSE_LITERAL_EXPRESSION");
  IElementType FILENAME_LOAD_VALUE = new StarlarkElementType("FILENAME_LOAD_VALUE");
  IElementType FLOAT_LITERAL_EXPRESSION = new StarlarkElementType("FLOAT_LITERAL_EXPRESSION");
  IElementType FOR_STATEMENT = new StarlarkElementType("FOR_STATEMENT");
  IElementType FUNCTION_DECLARATION = new StarlarkElementType("FUNCTION_DECLARATION");
  IElementType GENERATOR_EXPRESSION = new StarlarkElementType("GENERATOR_EXPRESSION");
  IElementType IF_STATEMENT = new StarlarkElementType("IF_STATEMENT");
  IElementType INTEGER_LITERAL_EXPRESSION = new StarlarkElementType("INTEGER_LITERAL_EXPRESSION");
  IElementType KEYWORD_ARGUMENT_EXPRESSION = new StarlarkElementType("KEYWORD_ARGUMENT_EXPRESSION");
  IElementType KEYWORD_ONLY_BOUNDARY = new StarlarkElementType("KEYWORD_ONLY_BOUNDARY");
  IElementType KEYWORD_VARIADIC_PARAMETER = new StarlarkElementType("KEYWORD_VARIADIC_PARAMETER");
  IElementType KEY_VALUE_EXPRESSION = new StarlarkElementType("KEY_VALUE_EXPRESSION");
  IElementType LAMBDA_EXPRESSION = new StarlarkElementType("LAMBDA_EXPRESSION");
  IElementType LIST_COMP_EXPRESSION = new StarlarkElementType("LIST_COMP_EXPRESSION");
  IElementType LIST_LITERAL_EXPRESSION = new StarlarkElementType("LIST_LITERAL_EXPRESSION");
  IElementType LOAD_STATEMENT = new StarlarkElementType("LOAD_STATEMENT");
  IElementType MANDATORY_PARAMETER = new StarlarkElementType("MANDATORY_PARAMETER");
  IElementType NAMED_LOAD_VALUE = new StarlarkElementType("NAMED_LOAD_VALUE");
  IElementType NONE_LITERAL_EXPRESSION = new StarlarkElementType("NONE_LITERAL_EXPRESSION");
  IElementType OPTIONAL_PARAMETER = new StarlarkElementType("OPTIONAL_PARAMETER");
  IElementType PARAMETER_LIST = new StarlarkElementType("PARAMETER_LIST");
  IElementType PARENTHESIZED_EXPRESSION = new StarlarkElementType("PARENTHESIZED_EXPRESSION");
  IElementType PASS_STATEMENT = new StarlarkElementType("PASS_STATEMENT");
  IElementType POSITIONAL_ARGUMENT_EXPRESSION = new StarlarkElementType("POSITIONAL_ARGUMENT_EXPRESSION");
  IElementType PREFIX_EXPRESSION = new StarlarkElementType("PREFIX_EXPRESSION");
  IElementType REFERENCE_EXPRESSION = new StarlarkElementType("REFERENCE_EXPRESSION");
  IElementType RETURN_STATEMENT = new StarlarkElementType("RETURN_STATEMENT");
  IElementType SLICE_EXPRESSION = new StarlarkElementType("SLICE_EXPRESSION");
  IElementType STAR_ARGUMENT_EXPRESSION = new StarlarkElementType("STAR_ARGUMENT_EXPRESSION");
  IElementType STAR_EXPRESSION = new StarlarkElementType("STAR_EXPRESSION");
  IElementType STATEMENT_LIST = new StarlarkElementType("STATEMENT_LIST");
  IElementType STRING_LITERAL_EXPRESSION = new StarlarkElementType("STRING_LITERAL_EXPRESSION");
  IElementType STRING_LOAD_VALUE = new StarlarkElementType("STRING_LOAD_VALUE");
  IElementType SUBSCRIPTION_EXPRESSION = new StarlarkElementType("SUBSCRIPTION_EXPRESSION");
  IElementType TRUE_LITERAL_EXPRESSION = new StarlarkElementType("TRUE_LITERAL_EXPRESSION");
  IElementType TUPLE_EXPRESSION = new StarlarkElementType("TUPLE_EXPRESSION");
  IElementType TYPE_ALIAS_STATEMENT = new StarlarkElementType("TYPE_ALIAS_STATEMENT");
  IElementType TYPE_ANNOTATION = new StarlarkElementType("TYPE_ANNOTATION");
  IElementType TYPE_DECLARATION_STATEMENT = new StarlarkElementType("TYPE_DECLARATION_STATEMENT");
  IElementType TYPE_PARAMETER = new StarlarkElementType("TYPE_PARAMETER");
  IElementType TYPE_PARAMETER_LIST = new StarlarkElementType("TYPE_PARAMETER_LIST");
  IElementType VARIADIC_PARAMETER = new StarlarkElementType("VARIADIC_PARAMETER");

  IElementType AND = new StarlarkTokenType("&");
  IElementType ANDEQ = new StarlarkTokenType("&=");
  IElementType AND_KEYWORD = new StarlarkTokenType("and");
  IElementType ASSERT_KEYWORD = new StarlarkTokenType("assert");
  IElementType ASYNC_KEYWORD = new StarlarkTokenType("async");
  IElementType AS_KEYWORD = new StarlarkTokenType("as");
  IElementType AWAIT_KEYWORD = new StarlarkTokenType("await");
  IElementType BREAK_KEYWORD = new StarlarkTokenType("break");
  IElementType BYTES = new StarlarkTokenType("bytes");
  IElementType CLASS_KEYWORD = new StarlarkTokenType("class");
  IElementType COLON = new StarlarkTokenType(":");
  IElementType COMMA = new StarlarkTokenType(",");
  IElementType COMMENT = new StarlarkTokenType("comment");
  IElementType CONTINUE_KEYWORD = new StarlarkTokenType("continue");
  IElementType DEDENT = new StarlarkTokenType("dedent");
  IElementType DEF_KEYWORD = new StarlarkTokenType("def");
  IElementType DEL_KEYWORD = new StarlarkTokenType("del");
  IElementType DIV = new StarlarkTokenType("/");
  IElementType DIVEQ = new StarlarkTokenType("/=");
  IElementType DOT = new StarlarkTokenType(".");
  IElementType ELIF_KEYWORD = new StarlarkTokenType("elif");
  IElementType ELLIPSIS = new StarlarkTokenType("...");
  IElementType ELSE_KEYWORD = new StarlarkTokenType("else");
  IElementType EQ = new StarlarkTokenType("=");
  IElementType EQEQ = new StarlarkTokenType("==");
  IElementType EXCEPT_KEYWORD = new StarlarkTokenType("except");
  IElementType EXP = new StarlarkTokenType("**");
  IElementType FALSE_KEYWORD = new StarlarkTokenType("False");
  IElementType FINALLY_KEYWORD = new StarlarkTokenType("finally");
  IElementType FLOAT = new StarlarkTokenType("float");
  IElementType FLOORDIV = new StarlarkTokenType("//");
  IElementType FLOORDIVEQ = new StarlarkTokenType("//=");
  IElementType FOR_KEYWORD = new StarlarkTokenType("for");
  IElementType FROM_KEYWORD = new StarlarkTokenType("from");
  IElementType GE = new StarlarkTokenType(">=");
  IElementType GLOBAL_KEYWORD = new StarlarkTokenType("global");
  IElementType GT = new StarlarkTokenType(">");
  IElementType GTGT = new StarlarkTokenType(">>");
  IElementType GTGTEQ = new StarlarkTokenType(">>=");
  IElementType IDENTIFIER = new StarlarkTokenType("identifier");
  IElementType IF_KEYWORD = new StarlarkTokenType("if");
  IElementType IMPORT_KEYWORD = new StarlarkTokenType("import");
  IElementType INCONSISTENT_DEDENT = new StarlarkTokenType("inconsistent dedent");
  IElementType INDENT = new StarlarkTokenType("indent");
  IElementType INT = new StarlarkTokenType("integer");
  IElementType IN_KEYWORD = new StarlarkTokenType("in");
  IElementType IS_KEYWORD = new StarlarkTokenType("is");
  IElementType LAMBDA_KEYWORD = new StarlarkTokenType("lambda");
  IElementType LBRACE = new StarlarkTokenType("{");
  IElementType LBRACKET = new StarlarkTokenType("[");
  IElementType LE = new StarlarkTokenType("<=");
  IElementType LINE_BREAK = new StarlarkTokenType("LINE_BREAK");
  IElementType LINE_CONTINUATION = new StarlarkTokenType("LINE_CONTINUATION");
  IElementType LOAD_KEYWORD = new StarlarkTokenType("load");
  IElementType LPAR = new StarlarkTokenType("(");
  IElementType LT = new StarlarkTokenType("<");
  IElementType LTLT = new StarlarkTokenType("<<");
  IElementType LTLTEQ = new StarlarkTokenType("<<=");
  IElementType MINUS = new StarlarkTokenType("-");
  IElementType MINUSEQ = new StarlarkTokenType("-=");
  IElementType MULT = new StarlarkTokenType("*");
  IElementType MULTEQ = new StarlarkTokenType("*=");
  IElementType NE = new StarlarkTokenType("!=");
  IElementType NONE_KEYWORD = new StarlarkTokenType("None");
  IElementType NONLOCAL_KEYWORD = new StarlarkTokenType("nonlocal");
  IElementType NOT_KEYWORD = new StarlarkTokenType("not");
  IElementType OR = new StarlarkTokenType("|");
  IElementType OREQ = new StarlarkTokenType("|=");
  IElementType OR_KEYWORD = new StarlarkTokenType("or");
  IElementType PASS_KEYWORD = new StarlarkTokenType("pass");
  IElementType PERC = new StarlarkTokenType("%");
  IElementType PERCEQ = new StarlarkTokenType("%=");
  IElementType PLUS = new StarlarkTokenType("+");
  IElementType PLUSEQ = new StarlarkTokenType("+=");
  IElementType RAISE_KEYWORD = new StarlarkTokenType("raise");
  IElementType RARROW = new StarlarkTokenType("->");
  IElementType RBRACE = new StarlarkTokenType("}");
  IElementType RBRACKET = new StarlarkTokenType("]");
  IElementType RETURN_KEYWORD = new StarlarkTokenType("return");
  IElementType RPAR = new StarlarkTokenType(")");
  IElementType SEMICOLON = new StarlarkTokenType(";");
  IElementType SPACE = new StarlarkTokenType("SPACE");
  IElementType STATEMENT_BREAK = new StarlarkTokenType("end of statement");
  IElementType STRING = new StarlarkTokenType("string");
  IElementType TAB = new StarlarkTokenType("TAB");
  IElementType TILDE = new StarlarkTokenType("~");
  IElementType TRUE_KEYWORD = new StarlarkTokenType("True");
  IElementType TRY_KEYWORD = new StarlarkTokenType("try");
  IElementType TYPE_KEYWORD = new StarlarkTokenType("type");
  IElementType WHILE_KEYWORD = new StarlarkTokenType("while");
  IElementType WITH_KEYWORD = new StarlarkTokenType("with");
  IElementType XOR = new StarlarkTokenType("^");
  IElementType XOREQ = new StarlarkTokenType("^=");
  IElementType YIELD_KEYWORD = new StarlarkTokenType("yield");

  class Factory {
    public static PsiElement createElement(ASTNode node) {
      IElementType type = node.getElementType();
      if (type == ARGUMENT_LIST) {
        return new StarlarkArgumentListImpl(node);
      }
      else if (type == ASSIGNMENT_STATEMENT) {
        return new StarlarkAssignmentStatementImpl(node);
      }
      else if (type == AUG_ASSIGNMENT_STATEMENT) {
        return new StarlarkAugAssignmentStatementImpl(node);
      }
      else if (type == BINARY_EXPRESSION) {
        return new StarlarkBinaryExpressionImpl(node);
      }
      else if (type == BREAK_STATEMENT) {
        return new StarlarkBreakStatementImpl(node);
      }
      else if (type == CALL_EXPRESSION) {
        return new StarlarkCallExpressionImpl(node);
      }
      else if (type == CONDITIONAL_EXPRESSION) {
        return new StarlarkConditionalExpressionImpl(node);
      }
      else if (type == CONTINUE_STATEMENT) {
        return new StarlarkContinueStatementImpl(node);
      }
      else if (type == DICT_COMP_EXPRESSION) {
        return new StarlarkDictCompExpressionImpl(node);
      }
      else if (type == DICT_LITERAL_EXPRESSION) {
        return new StarlarkDictLiteralExpressionImpl(node);
      }
      else if (type == DOUBLE_STAR_EXPRESSION) {
        return new StarlarkDoubleStarExpressionImpl(node);
      }
      else if (type == ELLIPSIS_EXPRESSION) {
        return new StarlarkEllipsisExpressionImpl(node);
      }
      else if (type == EXPRESSION_STATEMENT) {
        return new StarlarkExpressionStatementImpl(node);
      }
      else if (type == FALSE_LITERAL_EXPRESSION) {
        return new StarlarkFalseLiteralExpressionImpl(node);
      }
      else if (type == FILENAME_LOAD_VALUE) {
        return new StarlarkFilenameLoadValueImpl(node);
      }
      else if (type == FLOAT_LITERAL_EXPRESSION) {
        return new StarlarkFloatLiteralExpressionImpl(node);
      }
      else if (type == FOR_STATEMENT) {
        return new StarlarkForStatementImpl(node);
      }
      else if (type == FUNCTION_DECLARATION) {
        return new StarlarkFunctionDeclarationImpl(node);
      }
      else if (type == GENERATOR_EXPRESSION) {
        return new StarlarkGeneratorExpressionImpl(node);
      }
      else if (type == IF_STATEMENT) {
        return new StarlarkIfStatementImpl(node);
      }
      else if (type == INTEGER_LITERAL_EXPRESSION) {
        return new StarlarkIntegerLiteralExpressionImpl(node);
      }
      else if (type == KEYWORD_ARGUMENT_EXPRESSION) {
        return new StarlarkKeywordArgumentExpressionImpl(node);
      }
      else if (type == KEYWORD_ONLY_BOUNDARY) {
        return new StarlarkKeywordOnlyBoundaryImpl(node);
      }
      else if (type == KEYWORD_VARIADIC_PARAMETER) {
        return new StarlarkKeywordVariadicParameterImpl(node);
      }
      else if (type == KEY_VALUE_EXPRESSION) {
        return new StarlarkKeyValueExpressionImpl(node);
      }
      else if (type == LAMBDA_EXPRESSION) {
        return new StarlarkLambdaExpressionImpl(node);
      }
      else if (type == LIST_COMP_EXPRESSION) {
        return new StarlarkListCompExpressionImpl(node);
      }
      else if (type == LIST_LITERAL_EXPRESSION) {
        return new StarlarkListLiteralExpressionImpl(node);
      }
      else if (type == LOAD_STATEMENT) {
        return new StarlarkLoadStatementImpl(node);
      }
      else if (type == MANDATORY_PARAMETER) {
        return new StarlarkMandatoryParameterImpl(node);
      }
      else if (type == NAMED_LOAD_VALUE) {
        return new StarlarkNamedLoadValueImpl(node);
      }
      else if (type == NONE_LITERAL_EXPRESSION) {
        return new StarlarkNoneLiteralExpressionImpl(node);
      }
      else if (type == OPTIONAL_PARAMETER) {
        return new StarlarkOptionalParameterImpl(node);
      }
      else if (type == PARAMETER_LIST) {
        return new StarlarkParameterListImpl(node);
      }
      else if (type == PARENTHESIZED_EXPRESSION) {
        return new StarlarkParenthesizedExpressionImpl(node);
      }
      else if (type == PASS_STATEMENT) {
        return new StarlarkPassStatementImpl(node);
      }
      else if (type == POSITIONAL_ARGUMENT_EXPRESSION) {
        return new StarlarkPositionalArgumentExpressionImpl(node);
      }
      else if (type == PREFIX_EXPRESSION) {
        return new StarlarkPrefixExpressionImpl(node);
      }
      else if (type == REFERENCE_EXPRESSION) {
        return new StarlarkReferenceExpressionImpl(node);
      }
      else if (type == RETURN_STATEMENT) {
        return new StarlarkReturnStatementImpl(node);
      }
      else if (type == SLICE_EXPRESSION) {
        return new StarlarkSliceExpressionImpl(node);
      }
      else if (type == STAR_ARGUMENT_EXPRESSION) {
        return new StarlarkStarArgumentExpressionImpl(node);
      }
      else if (type == STAR_EXPRESSION) {
        return new StarlarkStarExpressionImpl(node);
      }
      else if (type == STATEMENT_LIST) {
        return new StarlarkStatementListImpl(node);
      }
      else if (type == STRING_LITERAL_EXPRESSION) {
        return new StarlarkStringLiteralExpressionImpl(node);
      }
      else if (type == STRING_LOAD_VALUE) {
        return new StarlarkStringLoadValueImpl(node);
      }
      else if (type == SUBSCRIPTION_EXPRESSION) {
        return new StarlarkSubscriptionExpressionImpl(node);
      }
      else if (type == TRUE_LITERAL_EXPRESSION) {
        return new StarlarkTrueLiteralExpressionImpl(node);
      }
      else if (type == TUPLE_EXPRESSION) {
        return new StarlarkTupleExpressionImpl(node);
      }
      else if (type == TYPE_ALIAS_STATEMENT) {
        return new StarlarkTypeAliasStatementImpl(node);
      }
      else if (type == TYPE_ANNOTATION) {
        return new StarlarkTypeAnnotationImpl(node);
      }
      else if (type == TYPE_DECLARATION_STATEMENT) {
        return new StarlarkTypeDeclarationStatementImpl(node);
      }
      else if (type == TYPE_PARAMETER) {
        return new StarlarkTypeParameterImpl(node);
      }
      else if (type == TYPE_PARAMETER_LIST) {
        return new StarlarkTypeParameterListImpl(node);
      }
      else if (type == VARIADIC_PARAMETER) {
        return new StarlarkVariadicParameterImpl(node);
      }
      throw new AssertionError("Unknown element type: " + type);
    }
  }
}
