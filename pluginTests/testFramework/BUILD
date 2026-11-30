load("@rules_jvm//:jvm.bzl", "jvm_library")

# Hand-maintained. It mirrors pluginTests/testFramework/BUILD.bazel, but it compiles the open-source variant of
# PluginTestsCompat from compat/hirschgarten.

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
    visibility = ["//visibility:public"],
    deps = [
        # do not sort,
        "@lib//:kotlin-stdlib",
        "@community//platform/util",
        "@community//platform/util-rt",
        "@community//platform/testFramework",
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
