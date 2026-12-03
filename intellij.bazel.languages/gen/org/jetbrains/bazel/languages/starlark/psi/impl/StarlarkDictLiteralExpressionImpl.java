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

public class StarlarkDictLiteralExpressionImpl extends StarlarkExpressionImpl implements StarlarkDictLiteralExpression {

  public StarlarkDictLiteralExpressionImpl(@NotNull ASTNode node) {
    super(node);
  }

  @Override
  public void accept(@NotNull StarlarkElementVisitor visitor) {
    visitor.visitDictLiteralExpression(this);
  }

  @Override
  public void accept(@NotNull PsiElementVisitor visitor) {
    if (visitor instanceof StarlarkElementVisitor) accept((StarlarkElementVisitor)visitor);
    else super.accept(visitor);
  }

  @Override
  @NotNull
  public List<StarlarkDoubleStarExpression> getDoubleStarExpressionList() {
    return PsiTreeUtil.getChildrenOfTypeAsList(this, StarlarkDoubleStarExpression.class);
  }

  @Override
  @NotNull
  public List<StarlarkKeyValueExpression> getKeyValueExpressionList() {
    return PsiTreeUtil.getChildrenOfTypeAsList(this, StarlarkKeyValueExpression.class);
  }

}
