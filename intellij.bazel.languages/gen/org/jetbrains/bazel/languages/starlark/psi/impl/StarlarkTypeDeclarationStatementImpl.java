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

public class StarlarkTypeDeclarationStatementImpl extends StarlarkStatementImpl implements StarlarkTypeDeclarationStatement {

  public StarlarkTypeDeclarationStatementImpl(@NotNull ASTNode node) {
    super(node);
  }

  @Override
  public void accept(@NotNull StarlarkElementVisitor visitor) {
    visitor.visitTypeDeclarationStatement(this);
  }

  @Override
  public void accept(@NotNull PsiElementVisitor visitor) {
    if (visitor instanceof StarlarkElementVisitor) accept((StarlarkElementVisitor)visitor);
    else super.accept(visitor);
  }

  @Override
  @NotNull
  public StarlarkExpression getExpression() {
    return findNotNullChildByClass(StarlarkExpression.class);
  }

  @Override
  @NotNull
  public StarlarkTypeAnnotation getTypeAnnotation() {
    return findNotNullChildByClass(StarlarkTypeAnnotation.class);
  }

  @Override
  @NotNull
  public List<StarlarkExpression> getTargets() {
    return StarlarkPsiImplUtil.getTargets(this);
  }

}
