// This is a generated file. Not intended for manual editing.
package org.jetbrains.bazel.languages.starlark.psi;

import org.jetbrains.annotations.*;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.psi.PsiLanguageInjectionHost;
import com.intellij.psi.PsiNameIdentifierOwner;

public class StarlarkElementVisitor extends PsiElementVisitor {

  public void visitArgument(@NotNull StarlarkArgument o) {
    visitElement(o);
  }

  public void visitArgumentList(@NotNull StarlarkArgumentList o) {
    visitElement(o);
  }

  public void visitAssignmentStatement(@NotNull StarlarkAssignmentStatement o) {
    visitStatement(o);
    // visitBindingSite(o);
    // visitAssignment(o);
    // visitTypeAnnotationOwner(o);
  }

  public void visitAugAssignmentStatement(@NotNull StarlarkAugAssignmentStatement o) {
    visitStatement(o);
    // visitAssignment(o);
    // visitOperation(o);
  }

  public void visitBinaryExpression(@NotNull StarlarkBinaryExpression o) {
    visitExpression(o);
    // visitOperation(o);
  }

  public void visitBreakStatement(@NotNull StarlarkBreakStatement o) {
    visitStatement(o);
  }

  public void visitCallExpression(@NotNull StarlarkCallExpression o) {
    visitExpression(o);
    // visitPsiNameIdentifierOwner(o);
  }

  public void visitCompoundStatement(@NotNull StarlarkCompoundStatement o) {
    visitStatement(o);
  }

  public void visitComprehensionExpression(@NotNull StarlarkComprehensionExpression o) {
    visitExpression(o);
    // visitBindingSite(o);
  }

  public void visitConditionalExpression(@NotNull StarlarkConditionalExpression o) {
    visitExpression(o);
  }

  public void visitContinueStatement(@NotNull StarlarkContinueStatement o) {
    visitStatement(o);
  }

  public void visitDictCompExpression(@NotNull StarlarkDictCompExpression o) {
    visitComprehensionExpression(o);
  }

  public void visitDictLiteralExpression(@NotNull StarlarkDictLiteralExpression o) {
    visitExpression(o);
  }

  public void visitDoubleStarExpression(@NotNull StarlarkDoubleStarExpression o) {
    visitElement(o);
  }

  public void visitEllipsisExpression(@NotNull StarlarkEllipsisExpression o) {
    visitExpression(o);
  }

  public void visitExpression(@NotNull StarlarkExpression o) {
    visitElement(o);
  }

  public void visitExpressionStatement(@NotNull StarlarkExpressionStatement o) {
    visitStatement(o);
  }

  public void visitFalseLiteralExpression(@NotNull StarlarkFalseLiteralExpression o) {
    visitLiteralExpression(o);
  }

  public void visitFilenameLoadValue(@NotNull StarlarkFilenameLoadValue o) {
    visitLoadValue(o);
  }

  public void visitFloatLiteralExpression(@NotNull StarlarkFloatLiteralExpression o) {
    visitLiteralExpression(o);
  }

  public void visitForStatement(@NotNull StarlarkForStatement o) {
    visitCompoundStatement(o);
    // visitBindingSite(o);
  }

  public void visitFunctionDeclaration(@NotNull StarlarkFunctionDeclaration o) {
    visitCompoundStatement(o);
    // visitNamedElement(o);
    // visitCallable(o);
    // visitTypeAnnotationOwner(o);
    // visitTypeParameterOwner(o);
  }

  public void visitGeneratorExpression(@NotNull StarlarkGeneratorExpression o) {
    visitComprehensionExpression(o);
  }

  public void visitIfStatement(@NotNull StarlarkIfStatement o) {
    visitCompoundStatement(o);
  }

  public void visitIntegerLiteralExpression(@NotNull StarlarkIntegerLiteralExpression o) {
    visitLiteralExpression(o);
  }

  public void visitKeyValueExpression(@NotNull StarlarkKeyValueExpression o) {
    visitElement(o);
  }

  public void visitKeywordArgumentExpression(@NotNull StarlarkKeywordArgumentExpression o) {
    visitArgument(o);
  }

  public void visitKeywordOnlyBoundary(@NotNull StarlarkKeywordOnlyBoundary o) {
    visitElement(o);
  }

  public void visitKeywordVariadicParameter(@NotNull StarlarkKeywordVariadicParameter o) {
    visitParameter(o);
  }

  public void visitLambdaExpression(@NotNull StarlarkLambdaExpression o) {
    visitExpression(o);
    // visitCallable(o);
  }

  public void visitListCompExpression(@NotNull StarlarkListCompExpression o) {
    visitComprehensionExpression(o);
  }

  public void visitListLiteralExpression(@NotNull StarlarkListLiteralExpression o) {
    visitSequenceExpression(o);
  }

  public void visitLiteralExpression(@NotNull StarlarkLiteralExpression o) {
    visitExpression(o);
  }

  public void visitLoadStatement(@NotNull StarlarkLoadStatement o) {
    visitStatement(o);
  }

  public void visitLoadValue(@NotNull StarlarkLoadValue o) {
    visitElement(o);
  }

  public void visitMandatoryParameter(@NotNull StarlarkMandatoryParameter o) {
    visitParameter(o);
  }

  public void visitNamedLoadValue(@NotNull StarlarkNamedLoadValue o) {
    visitLoadValue(o);
    // visitNamedElement(o);
  }

  public void visitNoneLiteralExpression(@NotNull StarlarkNoneLiteralExpression o) {
    visitLiteralExpression(o);
  }

  public void visitOptionalParameter(@NotNull StarlarkOptionalParameter o) {
    visitParameter(o);
  }

  public void visitParameter(@NotNull StarlarkParameter o) {
    visitElement(o);
    // visitNamedElement(o);
    // visitTypeAnnotationOwner(o);
  }

  public void visitParameterList(@NotNull StarlarkParameterList o) {
    visitElement(o);
  }

  public void visitParenthesizedExpression(@NotNull StarlarkParenthesizedExpression o) {
    visitExpression(o);
  }

  public void visitPassStatement(@NotNull StarlarkPassStatement o) {
    visitStatement(o);
  }

  public void visitPositionalArgumentExpression(@NotNull StarlarkPositionalArgumentExpression o) {
    visitArgument(o);
  }

  public void visitPrefixExpression(@NotNull StarlarkPrefixExpression o) {
    visitExpression(o);
    // visitOperation(o);
  }

  public void visitReferenceExpression(@NotNull StarlarkReferenceExpression o) {
    visitExpression(o);
    // visitNamedElement(o);
  }

  public void visitReturnStatement(@NotNull StarlarkReturnStatement o) {
    visitStatement(o);
  }

  public void visitSequenceExpression(@NotNull StarlarkSequenceExpression o) {
    visitExpression(o);
  }

  public void visitSliceExpression(@NotNull StarlarkSliceExpression o) {
    visitExpression(o);
  }

  public void visitStarArgumentExpression(@NotNull StarlarkStarArgumentExpression o) {
    visitArgument(o);
  }

  public void visitStarExpression(@NotNull StarlarkStarExpression o) {
    visitExpression(o);
  }

  public void visitStatement(@NotNull StarlarkStatement o) {
    visitElement(o);
  }

  public void visitStatementList(@NotNull StarlarkStatementList o) {
    visitElement(o);
  }

  public void visitStringLiteralExpression(@NotNull StarlarkStringLiteralExpression o) {
    visitLiteralExpression(o);
    // visitPsiLanguageInjectionHost(o);
  }

  public void visitStringLoadValue(@NotNull StarlarkStringLoadValue o) {
    visitLoadValue(o);
  }

  public void visitSubscriptionExpression(@NotNull StarlarkSubscriptionExpression o) {
    visitExpression(o);
  }

  public void visitTrueLiteralExpression(@NotNull StarlarkTrueLiteralExpression o) {
    visitLiteralExpression(o);
  }

  public void visitTupleExpression(@NotNull StarlarkTupleExpression o) {
    visitSequenceExpression(o);
  }

  public void visitTypeAliasStatement(@NotNull StarlarkTypeAliasStatement o) {
    visitStatement(o);
    // visitTypeParameterOwner(o);
    // visitTypeDeclaration(o);
  }

  public void visitTypeAnnotation(@NotNull StarlarkTypeAnnotation o) {
    visitElement(o);
  }

  public void visitTypeDeclarationStatement(@NotNull StarlarkTypeDeclarationStatement o) {
    visitStatement(o);
    // visitBindingSite(o);
    // visitTypeAnnotationOwner(o);
  }

  public void visitTypeParameter(@NotNull StarlarkTypeParameter o) {
    visitElement(o);
    // visitTypeDeclaration(o);
  }

  public void visitTypeParameterList(@NotNull StarlarkTypeParameterList o) {
    visitElement(o);
  }

  public void visitVariadicParameter(@NotNull StarlarkVariadicParameter o) {
    visitParameter(o);
  }

  public void visitElement(@NotNull StarlarkElement o) {
    super.visitElement(o);
  }

}
