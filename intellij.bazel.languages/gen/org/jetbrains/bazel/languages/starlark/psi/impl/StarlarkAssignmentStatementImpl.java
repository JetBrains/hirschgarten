// This is a generated file. Not intended for manual editing.
package org.jetbrains.bazel.languages.starlark.psi.impl;

import java.util.List;
import org.jetbrains.annotations.*;
import com.intellij.lang.ASTNode;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.psi.util.PsiTreeUtil;
import static org.jetbrains.bazel.languages.starlark.parser.generated.StarlarkTokenTypes.*;
import org.jetbrains.bazel.languages.starlark.psi.*;

public class StarlarkAssignmentStatementImpl extends StarlarkStatementImpl implements StarlarkAssignmentStatement {

  public StarlarkAssignmentStatementImpl(@NotNull ASTNode node) {
    super(node);
  }

  @Override
  public void accept(@NotNull StarlarkElementVisitor visitor) {
    visitor.visitAssignmentStatement(this);
  }

  @Override
  public void accept(@NotNull PsiElementVisitor visitor) {
    if (visitor instanceof StarlarkElementVisitor) accept((StarlarkElementVisitor)visitor);
    else super.accept(visitor);
  }

  @Override
  @NotNull
  public List<StarlarkExpression> getExpressionList() {
    return PsiTreeUtil.getChildrenOfTypeAsList(this, StarlarkExpression.class);
  }

  @Override
  @Nullable
  public StarlarkTypeAnnotation getTypeAnnotation() {
    return findChildByClass(StarlarkTypeAnnotation.class);
  }

  @Override
  @NotNull
  public StarlarkExpression getLeftHandSide() {
    List<StarlarkExpression> p1 = getExpressionList();
    return p1.get(0);
  }

  @Override
  @Nullable
  public StarlarkExpression getRightHandSide() {
    List<StarlarkExpression> p1 = getExpressionList();
    return p1.size() < 2 ? null : p1.get(1);
  }

  @Override
  @NotNull
  public List<StarlarkExpression> getTargets() {
    return StarlarkPsiImplUtil.getTargets(this);
  }

}
