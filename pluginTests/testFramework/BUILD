load("@rules_java//java:java_library.bzl", "java_library")
load("@rules_jvm//:jvm.bzl", "jvm_library")

# Hand-maintained. It mirrors pluginTests/testFramework/BUILD.bazel, but it keeps only the dependencies that survive
# (resolvable in open-source checkout). Everything from @community//, @lib// and //platform/ comes from the SDK zip via commons.bzl.
# The name ends in `_test_lib`, so `jvm_library` adds the test dependencies of the SDK and keeps `runtime_deps`.

java_library(
    name = "testFramework_compat_resources",
    testonly = True,
    resource_strip_prefix = "pluginTests/testFramework/compat/hirschgarten/resources",
    resources = glob(["compat/hirschgarten/resources/**/*"]),
)

jvm_library(
    name = "testFramework_test_lib",
    testonly = True,
    srcs = glob(
        [
            "src/**/*.kt",
            "src/**/*.java",
            "src/**/*.form",
            "compat/hirschgarten/**/*.kt",
            "compat/hirschgarten/**/*.java",
            "compat/hirschgarten/**/*.form",
        ],
        allow_empty = True,
    ),
    module_name = "intellij.bazel.testFramework",
    resource_strip_prefix = "resources",
    resources = glob(
        ["resources/**/*"],
    ),
    visibility = ["//visibility:public"],
    runtime_deps = [
        ":testFramework_compat_resources",
    ],
    deps = [
        # do not sort,
        "//intellij.bazel.commons:commons",
        "//intellij.bazel.backend:backend",
        "//intellij.bazel.core:core",
        "//intellij.bazel.languages:languages",
        "//intellij.bazel.projectview:projectview",
        "//protobuf",
        "//intellij.bazel.bazelisk:bazelisk",
        "//java/intellij.bazel.java.common:bazel-java-common",
        "//aspect-sdk:libraries-bazel-aspect-sdk",
    ],
)

alias(
    name = "testFramework",
    testonly = True,
    actual = ":testFramework_test_lib",
    visibility = ["//visibility:public"],
)

exports_files(
    [
        "intellij.bazel.testFramework.iml",
    ],
    visibility = ["//visibility:public"],
)
