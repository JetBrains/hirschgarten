// This is a generated file. Not intended for manual editing.
package org.jetbrains.bazel.languages.starlark.psi;

import java.util.List;
import org.jetbrains.annotations.*;
import com.intellij.psi.PsiElement;

public interface StarlarkParameterList extends StarlarkElement {

  @NotNull
  List<StarlarkKeywordOnlyBoundary> getKeywordOnlyBoundaryList();

  @NotNull
  List<StarlarkParameter> getParameters();

}
