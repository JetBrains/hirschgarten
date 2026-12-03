// This is a generated file. Not intended for manual editing.
package org.jetbrains.bazel.languages.starlark.psi;

import java.util.List;
import org.jetbrains.annotations.*;
import com.intellij.psi.PsiElement;

public interface StarlarkAssignmentStatement extends StarlarkStatement, StarlarkBindingSite, StarlarkAssignment, StarlarkTypeAnnotationOwner {

  @NotNull
  List<StarlarkExpression> getExpressionList();

  @Nullable
  StarlarkTypeAnnotation getTypeAnnotation();

  @NotNull
  StarlarkExpression getLeftHandSide();

  @Nullable
  StarlarkExpression getRightHandSide();

  @NotNull
  List<StarlarkExpression> getTargets();

}
