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

public class StarlarkFunctionDeclarationImpl extends StarlarkNamedElementImpl implements StarlarkFunctionDeclaration {

  public StarlarkFunctionDeclarationImpl(@NotNull ASTNode node) {
    super(node);
  }

  public void accept(@NotNull StarlarkElementVisitor visitor) {
    visitor.visitFunctionDeclaration(this);
  }

  @Override
  public void accept(@NotNull PsiElementVisitor visitor) {
    if (visitor instanceof StarlarkElementVisitor) accept((StarlarkElementVisitor)visitor);
    else super.accept(visitor);
  }

  @Override
  @Nullable
  public StarlarkParameterList getParameterList() {
    return findChildByClass(StarlarkParameterList.class);
  }

  @Override
  @Nullable
  public StarlarkStatementList getStatementList() {
    return findChildByClass(StarlarkStatementList.class);
  }

  @Override
  @Nullable
  public StarlarkTypeAnnotation getTypeAnnotation() {
    return findChildByClass(StarlarkTypeAnnotation.class);
  }

  @Override
  @Nullable
  public StarlarkTypeParameterList getTypeParameterList() {
    return findChildByClass(StarlarkTypeParameterList.class);
  }

}
