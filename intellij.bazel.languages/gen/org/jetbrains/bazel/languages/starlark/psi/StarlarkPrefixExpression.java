// This is a generated file. Not intended for manual editing.
package org.jetbrains.bazel.languages.starlark.psi;

import java.util.List;
import org.jetbrains.annotations.*;
import com.intellij.psi.PsiElement;

public interface StarlarkPrefixExpression extends StarlarkExpression, StarlarkOperation {

  @Nullable
  StarlarkExpression getExpression();

  @NotNull
  PsiElement getOperator();

}
