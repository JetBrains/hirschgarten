// This is a generated file. Not intended for manual editing.
package org.jetbrains.bazel.languages.starlark.psi;

import java.util.List;
import org.jetbrains.annotations.*;
import com.intellij.psi.PsiElement;

public interface StarlarkAugAssignmentStatement extends StarlarkStatement, StarlarkAssignment, StarlarkOperation {

  @NotNull
  List<StarlarkExpression> getExpressionList();

  @Nullable
  StarlarkTypeAnnotation getTypeAnnotation();

  @NotNull
  StarlarkExpression getLeftHandSide();

  @Nullable
  StarlarkExpression getRightHandSide();

  @NotNull
  PsiElement getOperator();

}
