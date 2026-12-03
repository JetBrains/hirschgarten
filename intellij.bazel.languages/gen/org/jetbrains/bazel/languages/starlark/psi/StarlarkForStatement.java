// This is a generated file. Not intended for manual editing.
package org.jetbrains.bazel.languages.starlark.psi;

import java.util.List;
import org.jetbrains.annotations.*;
import com.intellij.psi.PsiElement;

public interface StarlarkForStatement extends StarlarkCompoundStatement, StarlarkBindingSite {

  @NotNull
  List<StarlarkExpression> getExpressionList();

  @Nullable
  StarlarkStatementList getStatementList();

  @NotNull
  List<StarlarkExpression> getTargets();

}
