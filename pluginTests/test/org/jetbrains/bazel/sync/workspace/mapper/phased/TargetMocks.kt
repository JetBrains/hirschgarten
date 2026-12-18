package org.jetbrains.bazel.sync.workspace.mapper.phased

import com.google.devtools.build.lib.query2.proto.proto2api.Build.Attribute
import com.google.devtools.build.lib.query2.proto.proto2api.Build.Rule
import com.google.devtools.build.lib.query2.proto.proto2api.Build.Target

fun createMockTarget(
  name: String,
  kind: String,
  deps: List<String> = emptyList(),
  exports: List<String> = emptyList(),
  runtimeDeps: List<String> = emptyList(),
  srcs: List<String> = emptyList(),
  resources: List<String> = emptyList(),
  tags: List<String> = emptyList(),
  generatorName: String? = null,
  testOnly: Boolean = false,
  isExecutable: Boolean? = null,
): Target {
  val rule =
    Rule
      .newBuilder()
      .setName(name)
      .setRuleClass(kind)
      .addAttribute(("deps" to deps).toListAttribute())
      .addAttribute(("exports" to exports).toListAttribute())
      .addAttribute(("runtime_deps" to runtimeDeps).toListAttribute())
      .addAttribute(("srcs" to srcs).toListAttribute())
      .addAttribute(("resources" to resources).toListAttribute())
      .addAttribute(("tags" to tags).toListAttribute())
      .addAttribute(("testonly" to testOnly).toBooleanAttribute())
      .apply {
        if (isExecutable != null) {
          addAttribute(("\$is_executable" to isExecutable).toBooleanAttribute())
        }
      }
      .apply {
        if (generatorName != null) {
          addAttribute(("generator_name" to generatorName).toStringAttribute())
        }
      }
      .build()

  return Target
    .newBuilder()
    .setType(Target.Discriminator.RULE)
    .setRule(rule)
    .build()
}

fun Pair<String, List<String>>.toListAttribute(): Attribute =
  Attribute
    .newBuilder()
    .setName(first)
    .setType(Attribute.Discriminator.STRING_LIST)
    .addAllStringListValue(second)
    .build()

fun Pair<String, String>.toStringAttribute(): Attribute =
  Attribute
    .newBuilder()
    .setName(first)
    .setType(Attribute.Discriminator.STRING)
    .setStringValue(second)
    .build()

fun Pair<String, Boolean>.toBooleanAttribute(): Attribute =
  Attribute
    .newBuilder()
    .setName(first)
    .setType(Attribute.Discriminator.BOOLEAN)
    .setBooleanValue(second)
    .build()
