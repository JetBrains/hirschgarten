package com.intellij.bazel.test

import com.intellij.openapi.application.PathManager
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.w3c.dom.Element
import java.nio.file.Files
import java.nio.file.Path
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.io.path.exists
import kotlin.io.path.extension
import kotlin.io.path.name
import kotlin.io.path.readText

internal class BazelPluginDescriptorConsistencyTest {

  companion object {
    private const val BAZEL_PLUGIN_MODULE = "intellij.bazel.plugin"
    private const val BAZEL_PLUGIN_XML = "plugins/bazel/intellij.bazel.plugin/resources/META-INF/plugin.xml"
    private const val DISTRIBUTIONS_JSON = "build/dist-distributions.json"
    private const val MODULES_XML = ".idea/modules.xml"

    private val ICON_EXTENSIONS = setOf("svg", "png")
    private val PLATFORM_PROVIDED_LIBRARIES = setOf("kotlin-stdlib")

    private val TARGET_PRODUCTS = listOf(
      ProductSpec(
        displayName = "GoLand",
        distributionKey = "GoLand",
        coreDescriptorRelativePath = "goland/resources/META-INF/GoLandPlugin.xml",
      ),
      ProductSpec(
        displayName = "PyCharm",
        distributionKey = "Python",
        coreDescriptorRelativePath = "python/ide-core/resources/META-INF/PythonPlugin.xml",
      ),
      ProductSpec(
        displayName = "CLion",
        distributionKey = "CLion",
        coreDescriptorRelativePath = "CIDR/clion/main/nolang/resources/META-INF/CLionPlugin.xml",
      ),
      ProductSpec(
        displayName = "IDEA Ultimate without Kotlin",
        distributionKey = "idea",
        coreDescriptorRelativePath = "ultimate/ultimate-resources/resources/META-INF/plugin.xml",
        excludedBundledPlugins = setOf("intellij.kotlin.plugin", "intellij.kotlin.basic.plugin"),
      ),
    )

    private val LANGUAGE_AND_TOOL_PLUGINS = listOf(
      "intellij.java.plugin",
      "intellij.kotlin.plugin",
      "intellij.python.community.plugin",
      "intellij.python.plugin",
      "intellij.go.plugin",
      "intellij.clion",
      "intellij.java.byteCodeViewer",
    )
  }

  private val repoRoot: Path = PathManager.getHomeDir().toAbsolutePath().normalize()
  private val bazelPluginXml: Path = repoRoot.resolve(BAZEL_PLUGIN_XML)
  private val xmlFactory: DocumentBuilderFactory = createXmlFactory()

  private val defaultXIncludeSearchDirs: List<Path> = listOf(
    repoRoot.resolve("community/platform/platform-resources/generated"),
    repoRoot.resolve("licenseCommon/generated"),
    repoRoot.resolve("community/platform/ide-core/resources"),
    repoRoot.resolve("community/python/resources"),
  )

  private val moduleImlPaths: Map<String, Path> by lazy { loadModuleImlPaths() }
  private val distributionsRoot: Map<String, Any?> by lazy { loadDistributionsRoot() }
  private val imlCache: MutableMap<String, ImlInfo> = HashMap()
  private val pluginCapabilitiesCache: MutableMap<String, PluginCapabilities> = HashMap()

  @Test
  fun `mandatory dependencies resolve in GoLand PyCharm CLion and IDEA without Kotlin`() {
    val pluginRoot = parseXml(bazelPluginXml)
    val contentModules = readContentModules(pluginRoot)
    val mandatoryModules = contentModules.filter { it.loading == "required" || it.loading == "embedded" }
    assertTrue(mandatoryModules.isNotEmpty(), "No required or embedded content modules found in $bazelPluginXml")

    val bazelOwnCapabilities = collectPluginCapabilities(
      descriptorPath = bazelPluginXml,
      searchDirs = defaultXIncludeSearchDirs + readImlInfo(BAZEL_PLUGIN_MODULE).productionRoots,
      requireModuleSetIncludes = false,
    )
    val bazelMandatoryModuleNames = mandatoryModules.mapTo(LinkedHashSet()) { it.name }

    val descriptorsToCheck = LinkedHashMap<String, DescriptorDependencies>()
    descriptorsToCheck[relativePath(bazelPluginXml)] = readDependencies(pluginRoot)
    for (entry in mandatoryModules) {
      val descriptorPath = findContentModuleXml(entry.name)
      descriptorsToCheck[relativePath(descriptorPath)] = readDependencies(parseXml(descriptorPath))
    }

    val violations = mutableListOf<String>()
    for (product in TARGET_PRODUCTS) {
      val productCapabilities = loadProductCapabilities(product)
      val availablePluginIds = productCapabilities.pluginIds + bazelOwnCapabilities.pluginIds
      val availableModules = productCapabilities.publicContentModules + bazelMandatoryModuleNames

      for ((descriptorRelPath, deps) in descriptorsToCheck) {
        val missingPlugins = deps.pluginIds.filter { it !in availablePluginIds }.sorted()
        val missingModules = deps.moduleNames.filter { it !in availableModules }.sorted()
        if (missingPlugins.isNotEmpty() || missingModules.isNotEmpty()) {
          violations.add(
            buildString {
              append("${product.displayName}: $descriptorRelPath has unresolved mandatory dependencies:")
              if (missingPlugins.isNotEmpty()) append(" plugins=$missingPlugins")
              if (missingModules.isNotEmpty()) append(" modules=$missingModules")
            },
          )
        }
      }
    }

    assertTrue(
      violations.isEmpty(),
      "Bazel plugin mandatory descriptors depend on plugins or modules missing in supported IDEs:\n" +
        violations.joinToString("\n") { "  - $it" },
    )
  }

  @Test
  fun `content modules with icons use embedded loading`() {
    val contentModules = readContentModules(parseXml(bazelPluginXml))
    val modulesWithIcons = mutableListOf<ContentModuleEntry>()

    for (entry in contentModules) {
      val hasIcons = readImlInfo(entry.name).productionRoots.any { root ->
        val iconsDir = root.resolve("icons")
        Files.isDirectory(iconsDir) && Files.walk(iconsDir).use { paths ->
          paths.anyMatch { Files.isRegularFile(it) && it.extension.lowercase() in ICON_EXTENSIONS }
        }
      }
      if (hasIcons) {
        modulesWithIcons.add(entry)
      }
    }

    assertTrue(modulesWithIcons.isNotEmpty(), "Expected at least one Bazel content module to contain icons under icons/")

    val nonEmbedded = modulesWithIcons.filter { it.loading != "embedded" }
    assertTrue(
      nonEmbedded.isEmpty(),
      "Bazel content modules containing icons must use loading=\"embedded\" in $bazelPluginXml: " +
        nonEmbedded.joinToString { "${it.name} (loading=${it.loading ?: "optional"})" },
    )
  }

  @Test
  fun `content modules do not duplicate direct libraries`() {
    val contentModules = readContentModules(parseXml(bazelPluginXml))
    val ownersByLibrary = LinkedHashMap<String, MutableList<String>>()

    for (entry in contentModules) {
      for (library in readImlInfo(entry.name).productionDirectLibraries) {
        if (library in PLATFORM_PROVIDED_LIBRARIES) continue
        ownersByLibrary.computeIfAbsent(library) { mutableListOf() }.add(entry.name)
      }
    }

    val duplicated = ownersByLibrary.filterValues { it.size > 1 }
    assertTrue(
      duplicated.isEmpty(),
      "Direct library dependencies must not be declared in multiple Bazel content modules " +
        "(depend on a shared wrapper module instead):\n" +
        duplicated.entries.joinToString("\n") { (lib, owners) -> "  - $lib: ${owners.sorted()}" },
    )
  }

  @Test
  fun `content module descriptors declare Bazel and language plugin runtime dependencies`() {
    val contentModules = readContentModules(parseXml(bazelPluginXml))
    val bazelContentModuleNames = contentModules.mapTo(LinkedHashSet()) { it.name }
    val externalModuleToPluginIds = loadExternalPluginModuleOwners()
    val violations = mutableListOf<String>()

    for (entry in contentModules) {
      val moduleName = entry.name
      val imlDeps = readImlInfo(moduleName).productionModuleDeps
      val xmlPath = findContentModuleXml(moduleName)
      val xmlDeps = readDependencies(parseXml(xmlPath))
      val relXmlPath = relativePath(xmlPath)

      for (dep in imlDeps.sorted()) {
        if (dep in bazelContentModuleNames) {
          if (dep !in xmlDeps.moduleNames) {
            violations.add(
              "$moduleName ($relXmlPath): .iml depends on Bazel module '$dep', " +
                "but <dependencies> does not declare <module name=\"$dep\"/>",
            )
          }
          continue
        }

        val providerPluginIdSets = externalModuleToPluginIds[dep] ?: continue
        val satisfiedByModule = dep in xmlDeps.moduleNames
        val satisfiedByPlugin = providerPluginIdSets.any { ids -> ids.any { it in xmlDeps.pluginIds } }
        if (!satisfiedByModule && !satisfiedByPlugin) {
          val expectedPlugins = providerPluginIdSets.flatten().distinct().sorted()
          violations.add(
            "$moduleName ($relXmlPath): .iml depends on '$dep', " +
              "but <dependencies> declares neither <module name=\"$dep\"/> nor a plugin dependency on $expectedPlugins",
          )
        }
      }
    }

    assertTrue(
      violations.isEmpty(),
      "Bazel content module XML descriptors are missing runtime dependencies present in their .iml files:\n" +
        violations.joinToString("\n") { "  - $it" },
    )
  }

  private fun loadProductCapabilities(product: ProductSpec): PluginCapabilities {
    val coreXml = repoRoot.resolve(product.coreDescriptorRelativePath)
    val coreCapabilities = collectPluginCapabilities(
      descriptorPath = coreXml,
      searchDirs = defaultXIncludeSearchDirs,
      requireModuleSetIncludes = true,
    )

    val pluginIds = LinkedHashSet(coreCapabilities.pluginIds)
    val publicContentModules = LinkedHashSet(coreCapabilities.publicContentModules)

    val bundledModules = loadBundledPluginsForProduct(product.distributionKey) - product.excludedBundledPlugins
    assertTrue(bundledModules.isNotEmpty(), "No bundled plugins found for ${product.displayName} in $DISTRIBUTIONS_JSON")

    for (bundledModule in bundledModules) {
      val capabilities = loadBundledPluginCapabilities(bundledModule)
      pluginIds.addAll(capabilities.pluginIds)
      publicContentModules.addAll(capabilities.publicContentModules)
    }

    return PluginCapabilities(
      pluginIds = pluginIds,
      publicContentModules = publicContentModules,
    )
  }

  private fun loadBundledPluginCapabilities(pluginModule: String): PluginCapabilities =
    pluginCapabilitiesCache.getOrPut(pluginModule) {
      val pluginXml = findPluginXml(pluginModule)
      collectPluginCapabilities(
        descriptorPath = pluginXml,
        searchDirs = defaultXIncludeSearchDirs + readImlInfo(pluginModule).productionRoots,
        requireModuleSetIncludes = false,
      )
    }

  private fun loadExternalPluginModuleOwners(): Map<String, MutableList<Set<String>>> {
    val result = LinkedHashMap<String, MutableList<Set<String>>>()
    for (pluginModule in LANGUAGE_AND_TOOL_PLUGINS) {
      val capabilities = loadBundledPluginCapabilities(pluginModule)
      check(capabilities.pluginIds.isNotEmpty()) { "No plugin id found for module '$pluginModule'" }
      val ownedModules = capabilities.publicContentModules + pluginModule
      for (owned in ownedModules) {
        result.computeIfAbsent(owned) { mutableListOf() }.add(capabilities.pluginIds)
      }
    }
    return result
  }

  private fun collectPluginCapabilities(
    descriptorPath: Path,
    searchDirs: List<Path>,
    requireModuleSetIncludes: Boolean,
  ): PluginCapabilities {
    val pluginIds = LinkedHashSet<String>()
    val publicContentModules = LinkedHashSet<String>()
    val visited = HashSet<Path>()

    fun visit(xmlPath: Path, isRootDescriptor: Boolean) {
      val normalized = xmlPath.toAbsolutePath().normalize()
      if (!visited.add(normalized)) return

      val root = parseXml(normalized)
      if (isRootDescriptor) {
        val declaredId = root.childElements("id").firstOrNull()?.textContent?.trim().orEmpty()
        val fallbackName = root.childElements("name").firstOrNull()?.textContent?.trim().orEmpty()
        val primaryId = declaredId.ifEmpty { fallbackName }
        if (primaryId.isNotEmpty()) {
          pluginIds.add(primaryId)
        }
      }

      for (alias in root.childElements("module")) {
        alias.attributeOrNull("value")?.let(pluginIds::add)
      }

      for (entry in readContentModules(root)) {
        if (entry.hasNamespace) {
          publicContentModules.add(entry.name)
        }
      }

      for (include in root.childElements("xi:include")) {
        val href = include.attributeOrNull("href") ?: continue
        val target = resolveXInclude(normalized, href, searchDirs)
        if (target != null) {
          visit(target, isRootDescriptor = false)
        }
        else if (requireModuleSetIncludes && href.contains("intellij.moduleSets.")) {
          error("Could not resolve module set xi:include '$href' from $normalized")
        }
      }
    }

    visit(descriptorPath, isRootDescriptor = true)
    return PluginCapabilities(
      pluginIds = pluginIds,
      publicContentModules = publicContentModules,
    )
  }

  private fun resolveXInclude(
    fromFile: Path,
    href: String,
    searchDirs: List<Path>,
  ): Path? {
    if (href.startsWith("/")) {
      val relative = href.removePrefix("/")
      for (dir in searchDirs) {
        val candidate = dir.resolve(relative).normalize()
        if (Files.isRegularFile(candidate)) return candidate
      }
      return null
    }
    val sibling = fromFile.parent.resolve(href).normalize()
    return sibling.takeIf { Files.isRegularFile(it) }
  }

  private fun readDependencies(root: Element): DescriptorDependencies {
    val pluginIds = LinkedHashSet<String>()
    val moduleNames = LinkedHashSet<String>()

    for (dependencies in root.childElements("dependencies")) {
      for (plugin in dependencies.childElements("plugin")) {
        plugin.attributeOrNull("id")?.let(pluginIds::add)
      }
      for (module in dependencies.childElements("module")) {
        module.attributeOrNull("name")?.let(moduleNames::add)
      }
    }

    for (depends in root.childElements("depends")) {
      if (depends.getAttribute("optional") == "true") continue
      val id = depends.textContent?.trim().orEmpty()
      if (id.isNotEmpty()) {
        pluginIds.add(id)
      }
    }

    return DescriptorDependencies(pluginIds = pluginIds, moduleNames = moduleNames)
  }

  private fun readContentModules(root: Element): List<ContentModuleEntry> {
    val entries = mutableListOf<ContentModuleEntry>()
    for (content in root.childElements("content")) {
      val hasNamespace = content.attributeOrNull("namespace") != null
      for (module in content.childElements("module")) {
        val name = module.attributeOrNull("name") ?: continue
        entries.add(
          ContentModuleEntry(
            name = name,
            loading = module.attributeOrNull("loading"),
            hasNamespace = hasNamespace,
          ),
        )
      }
    }
    return entries
  }

  private fun findPluginXml(moduleName: String): Path =
    findResourceFile(moduleName, "META-INF/plugin.xml")

  private fun findContentModuleXml(moduleName: String): Path =
    findResourceFile(moduleName, "$moduleName.xml")

  private fun findResourceFile(moduleName: String, relativePath: String): Path {
    val roots = readImlInfo(moduleName).productionRoots
    for (root in roots) {
      val candidate = root.resolve(relativePath)
      if (Files.isRegularFile(candidate)) return candidate
    }
    error("Could not find '$relativePath' in production roots of '$moduleName': $roots")
  }

  private fun readImlInfo(moduleName: String): ImlInfo =
    imlCache.getOrPut(moduleName) {
      val imlPath = moduleImlPaths[moduleName]
        ?: error("Module '$moduleName' not found in $MODULES_XML")
      val moduleDir = imlPath.parent
      val root = parseXml(imlPath)
      val productionRoots = mutableListOf<Path>()
      val productionModuleDeps = LinkedHashSet<String>()
      val productionDirectLibraries = LinkedHashSet<String>()

      for (component in root.childElements("component")) {
        if (component.getAttribute("name") != "NewModuleRootManager") continue
        for (content in component.childElements("content")) {
          for (sourceFolder in content.childElements("sourceFolder")) {
            val isTest = sourceFolder.getAttribute("isTestSource") == "true" ||
              sourceFolder.getAttribute("type") == "java-test-resource"
            if (isTest) continue
            val url = sourceFolder.attributeOrNull("url") ?: continue
            val resolved = resolveModuleDirUrl(moduleDir, url) ?: continue
            productionRoots.add(resolved)
          }
        }
        for (orderEntry in component.childElements("orderEntry")) {
          val scope = orderEntry.attributeOrNull("scope")
          if (scope == "TEST" || scope == "PROVIDED") continue
          when (orderEntry.getAttribute("type")) {
            "module" -> {
              orderEntry.attributeOrNull("module-name")?.let(productionModuleDeps::add)
            }

            "library" -> {
              orderEntry.attributeOrNull("name")?.let(productionDirectLibraries::add)
            }

            "module-library" -> {
              for (library in orderEntry.childElements("library")) {
                val libraryName = library.attributeOrNull("name")
                  ?: library.childElements("CLASSES")
                    .flatMap { it.childElements("root") }
                    .firstNotNullOfOrNull { it.attributeOrNull("url") }
                if (libraryName != null) {
                  productionDirectLibraries.add(libraryName)
                }
              }
            }
          }
        }
      }

      ImlInfo(
        productionRoots = productionRoots,
        productionModuleDeps = productionModuleDeps,
        productionDirectLibraries = productionDirectLibraries,
      )
    }

  private fun resolveModuleDirUrl(moduleDir: Path, url: String): Path? {
    val prefix = "file://\$MODULE_DIR\$"
    return when {
      url == prefix -> moduleDir
      url.startsWith("$prefix/") -> moduleDir.resolve(url.removePrefix("$prefix/")).normalize()
      else -> null
    }
  }

  private fun loadModuleImlPaths(): Map<String, Path> {
    val modulesXml = parseXml(repoRoot.resolve(MODULES_XML))
    val result = LinkedHashMap<String, Path>()
    for (component in modulesXml.childElements("component")) {
      if (component.getAttribute("name") != "ProjectModuleManager") continue
      for (modules in component.childElements("modules")) {
        for (module in modules.childElements("module")) {
          val filepath = module.attributeOrNull("filepath") ?: continue
          val relativePath = filepath.removePrefix("\$PROJECT_DIR\$/")
          if (relativePath == filepath) continue
          val imlPath = repoRoot.resolve(relativePath)
          val moduleName = imlPath.name.removeSuffix(".iml")
          result[moduleName] = imlPath
        }
      }
    }
    check(result.isNotEmpty()) { "No JPS modules found in $MODULES_XML" }
    return result
  }

  @Suppress("UNCHECKED_CAST")
  private fun loadDistributionsRoot(): Map<String, Any?> {
    val candidates = buildList {
      System.getenv("TEST_SRCDIR")?.let { add(Path.of(it, "_main", DISTRIBUTIONS_JSON)) }
      System.getenv("RUNFILES_DIR")?.let { add(Path.of(it, "_main", DISTRIBUTIONS_JSON)) }
      add(repoRoot.resolve("bazel-bin").resolve(DISTRIBUTIONS_JSON))
      add(repoRoot.resolve("out/bazel-bin").resolve(DISTRIBUTIONS_JSON))
      add(repoRoot.resolve(DISTRIBUTIONS_JSON))
    }
    val jsonPath = candidates.firstOrNull { it.exists() }
      ?: error("Expected distribution manifest does not exist in any of: $candidates (run `bazel build //build:dist_distributions_index`)")
    return SimpleJsonParser(jsonPath.readText()).parse() as Map<String, Any?>
  }

  private fun loadBundledPluginsForProduct(productKey: String): Set<String> {
    val products = distributionsRoot["products"] as? Map<*, *>
      ?: error("Missing 'products' object in $DISTRIBUTIONS_JSON")
    val productObj = products[productKey] as? Map<*, *>
      ?: error("Missing product '$productKey' in $DISTRIBUTIONS_JSON")
    val bundledModules = productObj["bundledModules"] as? List<*>
      ?: error("Missing 'bundledModules' array for product '$productKey' in $DISTRIBUTIONS_JSON")
    return bundledModules.mapTo(LinkedHashSet()) { it as String }
  }

  private fun parseXml(path: Path): Element {
    check(path.exists()) { "Expected XML file does not exist: $path" }
    return Files.newInputStream(path).use { stream ->
      xmlFactory.newDocumentBuilder().parse(stream).documentElement
    }
  }

  @Suppress("HttpUrlsUsage")
  private fun createXmlFactory(): DocumentBuilderFactory =
    DocumentBuilderFactory.newDefaultInstance().apply {
      isNamespaceAware = false
      isValidating = false
      isXIncludeAware = false
      isExpandEntityReferences = false
      setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
      setFeature("http://xml.org/sax/features/external-general-entities", false)
      setFeature("http://xml.org/sax/features/external-parameter-entities", false)
      setFeature("http://xml.org/sax/features/validation", false)
      setFeature("http://apache.org/xml/features/nonvalidating/load-dtd-grammar", false)
      setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
      setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
      setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
    }

  private fun Element.childElements(tagName: String? = null): List<Element> {
    val children = childNodes
    val result = ArrayList<Element>()
    for (i in 0 until children.length) {
      val node = children.item(i)
      if (node is Element && (tagName == null || node.tagName == tagName)) {
        result.add(node)
      }
    }
    return result
  }

  private fun Element.attributeOrNull(name: String): String? =
    getAttribute(name).takeIf { it.isNotEmpty() }

  private fun relativePath(path: Path): String =
    repoRoot.relativize(path.toAbsolutePath().normalize()).toString().replace('\\', '/')

  private data class ProductSpec(
    val displayName: String,
    val distributionKey: String,
    val coreDescriptorRelativePath: String,
    val excludedBundledPlugins: Set<String> = emptySet(),
  )

  private data class ContentModuleEntry(
    val name: String,
    val loading: String?,
    val hasNamespace: Boolean,
  )

  private data class DescriptorDependencies(
    val pluginIds: Set<String>,
    val moduleNames: Set<String>,
  )

  private data class PluginCapabilities(
    val pluginIds: Set<String>,
    val publicContentModules: Set<String>,
  )

  private data class ImlInfo(
    val productionRoots: List<Path>,
    val productionModuleDeps: Set<String>,
    val productionDirectLibraries: Set<String>,
  )

  private class SimpleJsonParser(private val text: String) {
    private var pos: Int = 0

    fun parse(): Any? {
      skipWhitespace()
      val value = parseValue()
      skipWhitespace()
      check(pos == text.length) { "Unexpected trailing content at index $pos" }
      return value
    }

    private fun parseValue(): Any? {
      skipWhitespace()
      check(pos < text.length) { "Unexpected end of JSON" }
      return when (text[pos]) {
        '{' -> parseObject()
        '[' -> parseArray()
        '"' -> parseString()
        't' -> parseLiteral("true", true)
        'f' -> parseLiteral("false", false)
        'n' -> parseLiteral("null", null)
        else -> parseNumber()
      }
    }

    private fun parseObject(): Map<String, Any?> {
      expect('{')
      skipWhitespace()
      val result = LinkedHashMap<String, Any?>()
      if (peek() == '}') {
        pos++
        return result
      }
      while (true) {
        skipWhitespace()
        val key = parseString()
        skipWhitespace()
        expect(':')
        val value = parseValue()
        result[key] = value
        skipWhitespace()
        when (peek()) {
          ',' -> pos++

          '}' -> {
            pos++
            return result
          }

          else -> error("Expected ',' or '}' in JSON object at index $pos")
        }
      }
    }

    private fun parseArray(): List<Any?> {
      expect('[')
      skipWhitespace()
      val result = ArrayList<Any?>()
      if (peek() == ']') {
        pos++
        return result
      }
      while (true) {
        result.add(parseValue())
        skipWhitespace()
        when (peek()) {
          ',' -> pos++

          ']' -> {
            pos++
            return result
          }

          else -> error("Expected ',' or ']' in JSON array at index $pos")
        }
      }
    }

    private fun parseString(): String {
      expect('"')
      val sb = StringBuilder()
      while (pos < text.length) {
        val ch = text[pos++]
        when (ch) {
          '"' -> return sb.toString()

          '\\' -> {
            check(pos < text.length) { "Unterminated escape in JSON string" }
            val escaped = text[pos++]
            when (escaped) {
              '"', '\\', '/' -> sb.append(escaped)
              'b' -> sb.append('\b')
              'f' -> sb.append('\u000C')
              'n' -> sb.append('\n')
              'r' -> sb.append('\r')
              't' -> sb.append('\t')

              'u' -> {
                check(pos + 4 <= text.length) { "Invalid unicode escape at index $pos" }
                val codePoint = text.substring(pos, pos + 4).toInt(16)
                sb.append(Char(codePoint))
                pos += 4
              }

              else -> error("Invalid escape '\\$escaped' at index $pos")
            }
          }

          else -> sb.append(ch)
        }
      }
      error("Unterminated JSON string")
    }

    private fun parseLiteral(literal: String, value: Any?): Any? {
      check(text.startsWith(literal, pos)) { "Expected '$literal' at index $pos" }
      pos += literal.length
      return value
    }

    private fun parseNumber(): Number {
      val start = pos
      if (pos < text.length && text[pos] == '-') pos++
      while (pos < text.length && text[pos].isDigit()) pos++
      var isFloating = false
      if (pos < text.length && text[pos] == '.') {
        isFloating = true
        pos++
        while (pos < text.length && text[pos].isDigit()) pos++
      }
      if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
        isFloating = true
        pos++
        if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) pos++
        while (pos < text.length && text[pos].isDigit()) pos++
      }
      val raw = text.substring(start, pos)
      check(raw.isNotEmpty()) { "Invalid JSON token at index $start" }
      return if (isFloating) raw.toDouble() else raw.toLong()
    }

    private fun skipWhitespace() {
      while (pos < text.length && text[pos].isWhitespace()) {
        pos++
      }
    }

    private fun peek(): Char {
      check(pos < text.length) { "Unexpected end of JSON at index $pos" }
      return text[pos]
    }

    private fun expect(expected: Char) {
      check(peek() == expected) { "Expected '$expected' at index $pos" }
      pos++
    }
  }
}
