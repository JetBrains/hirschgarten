// This is a generated file. Not intended for manual editing.
package org.jetbrains.bazel.languages.starlark.psi;

import java.util.List;
import org.jetbrains.annotations.*;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiNameIdentifierOwner;
import com.intellij.navigation.ItemPresentation;

public interface StarlarkCallExpression extends StarlarkExpression, PsiNameIdentifierOwner {

  @NotNull
  StarlarkArgumentList getArgumentList();

  @NotNull
  StarlarkExpression getCallee();

  @Nullable
  String getName();

  @NotNull
  PsiElement setName(@NotNull String p1);

  @Nullable
  PsiElement getNameIdentifier();

  int getTextOffset();

  @Nullable
  ItemPresentation getPresentation();

}
