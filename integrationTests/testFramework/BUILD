"""
load("@rules_kotlin//kotlin:jvm.bzl", "kt_jvm_library")
load("//rules/testing:ide_starter.bzl", "IDE_STARTER_DEPS")

kt_jvm_library(
    name = "testFramework",
    testonly = True,
    srcs = glob(["src/**/*.kt"]),
    visibility = ["//visibility:public"],
    deps = [
        "//commons/src/main/kotlin/org/jetbrains/bazel/commons",
        "//integrationTests/testFramework/compat/hirschgarten",
        "//plugin-bazel",
        "//pluginTests/testFramework",
    ] + IDE_STARTER_DEPS,
)
"""
