// This is a generated file. Not intended for manual editing.
package org.jetbrains.bazel.languages.starlark.psi;

import java.util.List;
import org.jetbrains.annotations.*;
import com.intellij.psi.PsiElement;

public interface StarlarkTypeDeclarationStatement extends StarlarkStatement, StarlarkBindingSite, StarlarkTypeAnnotationOwner {

  @NotNull
  StarlarkExpression getExpression();

  @NotNull
  StarlarkTypeAnnotation getTypeAnnotation();

  @NotNull
  List<StarlarkExpression> getTargets();

}
