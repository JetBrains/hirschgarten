package org.jetbrains.bazel.languages.starlark.inspection

import com.intellij.psi.PsiElement
import org.jetbrains.bazel.languages.starlark.psi.StarlarkExpression
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.StarlarkLoadValue
import org.jetbrains.bazel.languages.starlark.psi.StarlarkReferenceExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.assignedValue
import org.jetbrains.bazel.languages.starlark.psi.ext.loadedSymbols
import org.jetbrains.bazel.languages.starlark.psi.ext.localName
import org.jetbrains.bazel.languages.starlark.psi.ext.localNameElement
import org.jetbrains.bazel.languages.starlark.psi.ext.simpleName
import org.jetbrains.bazel.languages.starlark.psi.ext.stringLiteralExpression
import org.jetbrains.bazel.languages.starlark.psi.ext.topLevelLoads

internal class StarlarkLoadedSymbol(
  val element: PsiElement,
  val localName: String,
  private val loadValue: StarlarkLoadValue,
) {
  val staticValueKind: StarlarkLiteralValueKind? by lazy(LazyThreadSafetyMode.NONE) {
    val declaration = loadValue.stringLiteralExpression?.reference?.resolve() as? StarlarkReferenceExpression ?: return@lazy null
    declaration.assignedValue?.literalValueKind
  }
}

internal class StarlarkFileLoadedSymbols private constructor(symbols: List<StarlarkLoadedSymbol>) {
  val isEmpty: Boolean = symbols.isEmpty()

  private val byName: Map<String, StarlarkLoadedSymbol> = symbols.associateBy { it.localName }

  private val byElement: Map<PsiElement, StarlarkLoadedSymbol> = buildMap {
    for (symbol in symbols) {
      put(symbol.element, symbol)
      symbol.element.parent?.let { put(it, symbol) }
    }
  }

  fun findByReference(element: PsiElement): StarlarkLoadedSymbol? {
    val name = (element as? StarlarkExpression)?.simpleName ?: return null
    val candidate = byName[name] ?: return null
    val resolved = element.reference?.resolve()
    if (resolved != null) {
      byElement[resolved]?.let { return it }
      if (resolved.containingFile == element.containingFile) return null
    }
    return candidate
  }

  companion object {
    fun create(file: StarlarkFile): StarlarkFileLoadedSymbols {
      val symbols = file.topLevelLoads
        .flatMap { it.loadedSymbols }
        .mapNotNull(::loadedSymbol)
        .toList()
      return StarlarkFileLoadedSymbols(symbols)
    }

    private fun loadedSymbol(value: StarlarkLoadValue): StarlarkLoadedSymbol? {
      val name = value.localName ?: return null
      val element = value.localNameElement ?: return null
      return StarlarkLoadedSymbol(element, name, value)
    }
  }
}
