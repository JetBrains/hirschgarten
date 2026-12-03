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
import com.intellij.navigation.ItemPresentation;

public class StarlarkCallExpressionImpl extends StarlarkExpressionImpl implements StarlarkCallExpression {

  public StarlarkCallExpressionImpl(@NotNull ASTNode node) {
    super(node);
  }

  @Override
  public void accept(@NotNull StarlarkElementVisitor visitor) {
    visitor.visitCallExpression(this);
  }

  @Override
  public void accept(@NotNull PsiElementVisitor visitor) {
    if (visitor instanceof StarlarkElementVisitor) accept((StarlarkElementVisitor)visitor);
    else super.accept(visitor);
  }

  @Override
  @NotNull
  public StarlarkArgumentList getArgumentList() {
    return findNotNullChildByClass(StarlarkArgumentList.class);
  }

  @Override
  @NotNull
  public StarlarkExpression getCallee() {
    return findNotNullChildByClass(StarlarkExpression.class);
  }

  @Override
  @Nullable
  public String getName() {
    return StarlarkPsiImplUtil.getName(this);
  }

  @Override
  @NotNull
  public PsiElement setName(@NotNull String p1) {
    return StarlarkPsiImplUtil.setName(this, p1);
  }

  @Override
  @Nullable
  public PsiElement getNameIdentifier() {
    return StarlarkPsiImplUtil.getNameIdentifier(this);
  }

  @Override
  public int getTextOffset() {
    return StarlarkPsiImplUtil.getTextOffset(this);
  }

  @Override
  @Nullable
  public ItemPresentation getPresentation() {
    return StarlarkPsiImplUtil.getPresentation(this);
  }

}
