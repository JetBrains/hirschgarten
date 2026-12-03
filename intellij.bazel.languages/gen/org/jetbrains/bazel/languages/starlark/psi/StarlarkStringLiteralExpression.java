// This is a generated file. Not intended for manual editing.
package org.jetbrains.bazel.languages.starlark.psi;

import java.util.List;
import org.jetbrains.annotations.*;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiLanguageInjectionHost;
import com.intellij.psi.LiteralTextEscaper;

public interface StarlarkStringLiteralExpression extends StarlarkLiteralExpression, PsiLanguageInjectionHost {

  boolean isValidHost();

  @NotNull
  PsiLanguageInjectionHost updateText(@NotNull String p1);

  @NotNull
  LiteralTextEscaper<? extends PsiLanguageInjectionHost> createLiteralTextEscaper();

}
