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
import com.intellij.psi.LiteralTextEscaper;
import com.intellij.psi.PsiLanguageInjectionHost;

public class StarlarkStringLiteralExpressionImpl extends StarlarkLiteralExpressionImpl implements StarlarkStringLiteralExpression {

  public StarlarkStringLiteralExpressionImpl(@NotNull ASTNode node) {
    super(node);
  }

  @Override
  public void accept(@NotNull StarlarkElementVisitor visitor) {
    visitor.visitStringLiteralExpression(this);
  }

  @Override
  public void accept(@NotNull PsiElementVisitor visitor) {
    if (visitor instanceof StarlarkElementVisitor) accept((StarlarkElementVisitor)visitor);
    else super.accept(visitor);
  }

  @Override
  public boolean isValidHost() {
    return StarlarkPsiImplUtil.isValidHost(this);
  }

  @Override
  @NotNull
  public PsiLanguageInjectionHost updateText(@NotNull String p1) {
    return StarlarkPsiImplUtil.updateText(this, p1);
  }

  @Override
  @NotNull
  public LiteralTextEscaper<? extends PsiLanguageInjectionHost> createLiteralTextEscaper() {
    return StarlarkPsiImplUtil.createLiteralTextEscaper(this);
  }

}
