package org.jetbrains.bazel.languages.starlark.index

import com.intellij.util.indexing.DataIndexer
import com.intellij.util.indexing.DefaultFileTypeSpecificInputFilter
import com.intellij.util.indexing.FileBasedIndexExtension
import com.intellij.util.indexing.FileContent
import com.intellij.util.indexing.ID
import com.intellij.util.indexing.impl.CollectionDataExternalizer
import com.intellij.util.io.EnumeratorStringDescriptor
import org.jetbrains.bazel.languages.starlark.StarlarkFileType
import org.jetbrains.bazel.languages.starlark.psi.StarlarkFile
import org.jetbrains.bazel.languages.starlark.psi.ext.loadedFileNameLiteral
import org.jetbrains.bazel.languages.starlark.psi.ext.loadedSymbols
import org.jetbrains.bazel.languages.starlark.psi.ext.stringContents
import org.jetbrains.bazel.languages.starlark.psi.ext.topLevelLoads

internal class StarlarkLoadsIndexExtension : FileBasedIndexExtension<String, Collection<String>>() {

  override fun getName(): ID<String, Collection<String>> = StarlarkLoadsIndex.NAME

  override fun dependsOnFileContent(): Boolean = true

  override fun getKeyDescriptor(): EnumeratorStringDescriptor = EnumeratorStringDescriptor.INSTANCE

  override fun getValueExternalizer(): CollectionDataExternalizer<String> = CollectionDataExternalizer(EnumeratorStringDescriptor.INSTANCE)

  override fun getInputFilter(): DefaultFileTypeSpecificInputFilter = DefaultFileTypeSpecificInputFilter(StarlarkFileType)

  override fun getVersion(): Int = 1

  override fun getIndexer(): DataIndexer<String, Collection<String>, FileContent> = DataIndexer { fileContent ->
    val indexes = mutableMapOf<String, MutableList<String>>()
    val file = fileContent.psiFile as? StarlarkFile ?: return@DataIndexer indexes
    for (loadStatement in file.topLevelLoads) {
      val loadFileName = loadStatement.loadedFileNameLiteral?.stringContents ?: continue
      for (loadValue in loadStatement.loadedSymbols) {
        val symbolName = loadValue.stringContents ?: continue
        indexes.getOrPut(symbolName, ::mutableListOf).add(loadFileName)
      }
    }
    indexes
  }
}
