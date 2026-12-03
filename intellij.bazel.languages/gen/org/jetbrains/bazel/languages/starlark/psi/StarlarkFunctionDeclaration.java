// This is a generated file. Not intended for manual editing.
package org.jetbrains.bazel.languages.starlark.psi;

import java.util.List;
import org.jetbrains.annotations.*;
import com.intellij.psi.PsiElement;

public interface StarlarkFunctionDeclaration extends StarlarkCompoundStatement, StarlarkNamedElement, StarlarkCallable, StarlarkTypeAnnotationOwner, StarlarkTypeParameterOwner {

  @Nullable
  StarlarkParameterList getParameterList();

  @Nullable
  StarlarkStatementList getStatementList();

  @Nullable
  StarlarkTypeAnnotation getTypeAnnotation();

  @Nullable
  StarlarkTypeParameterList getTypeParameterList();

}
