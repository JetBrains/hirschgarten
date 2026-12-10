load("@community//plugins/kotlin:kotlin_test_dependencies.bzl", "all_test_dep_targets")
load("//build:intellij_dev_ultimate.bzl", "idea_dev_test")

_TESTS_DIR = "tests/"

_TEST_MODULE = "intellij.bazel.pluginTests.clion"

_TEST_PACKAGE = "org.jetbrains.bazel.clion."

# The plugins that the tests need and that IntelliJ IDEA Ultimate does not bundle.
# Keep this list in sync with the `IntelliJ Ultimate Bazel CLion JUnit (dev mode)` runner of `intellij.yaml`.
CC_TEST_ADDITIONAL_MODULES = [
    "intellij.bazel.plugin",
    "intellij.clion",
    "intellij.clion.radler",
    "intellij.nativeDebug.plugin",
    "intellij.nativeProfiling.plugin",
    "intellij.cmake",
    "intellij.clion.meson",
    "intellij.clion.test.catch",
    "intellij.clion.test.google",
]

# The tests use no WSL, Docker or remote target, so the dev build skips the IJent binaries. The dev build also skips the
# `LLDBFrontend` binaries of the plugin: the debugger of a dev build finds them in the checkout.
_SKIP_BUILD_STEPS_FLAG = "-Dintellij.build.skip.build.steps=ijent.executable.downloading,download_lldbfrontend"

# The tests compile only against the CLion LanguageEngine test abstraction. These packages load Radler and the Rider
# backend at runtime, through `CC_TEST_RUNTIME_DEPS`.
_RUNTIME_ONLY_PACKAGES = ["//CIDR/clion-radler", "//rider/"]

# The compile dependencies of `:pluginTests.clion_test_lib` and of every test, in the order of the class path.
# Keep this list in sync with the `TEST` dependencies of `intellij.bazel.pluginTests.clion.iml`.
CC_TEST_DEPS = [
    # do not sort
    "//plugins/bazel/pluginTests/testFramework",
    "@lib//:kotlin-stdlib",
    "//CIDR/nativeDebug/plugin",
    "//CIDR/nativeProfiling/plugin",
    "//CIDR/clion",
    "//CIDR/cidr-projectModel",
    "//CIDR/cidr-psi-base",
    "//CIDR/clion-testFramework-nolang/junit5/core",
    "@community//platform/analysis-api:analysis",
    "@community//platform/core-api:core",
    "@community//platform/core-impl",
    "@community//platform/lang-api:lang",
    "@community//platform/lang-impl",
    "@community//platform/buildView",
    "@community//platform/testFramework",
    "@community//platform/testFramework/junit5",
    "@community//platform/projectModel-impl",
    "@community//platform/workspace/storage",
    "@community//libraries/assertj-core",
    "//plugins/bazel/intellij.bazel.commons:commons",
    "//plugins/bazel/intellij.bazel.backend:backend",
    "//plugins/bazel/intellij.bazel.core:core",
    "//plugins/bazel/intellij.bazel.languages:languages",
    "//plugins/bazel/clion/intellij.bazel.clion.common:bazel-clion-common",
    "//plugins/bazel/clion/intellij.bazel.clion.core:bazel-clion-core",
    "@community//libraries/junit6",
    "@community//libraries/junit6-params",
    "@community//platform/execution",
    "@community//platform/smRunner",
    "@community//platform/ide-core",
    "@community//platform/testRunner",
    "//CIDR/clion-testFramework-nolang/junit5/debugger",
    "//CIDR/cidr-common-testFramework/nolang",
    "//CIDR/clion-execution",
    "//CIDR/cidr-debugger/core",
    "@community//platform/xdebugger-api:debugger",
    "@community//platform/xdebugger-testFramework:debugger-testFramework",
    "//CIDR/cidr-runner",
    "//CIDR/cidr-debugger/backend-api:cidr-debugger-backend",
    "//CIDR/cidr-debugger/profiles/backend",
    "//CIDR/cidr-debugger/dap",
    "@community//platform/xdebugger-impl:debugger-impl",
    "@community//platform/projectModel-api:projectModel",
    "//plugins/bazel/clion/intellij.bazel.clion.test.google:bazel-clion-test-google",
    "//plugins/bazel/clion/intellij.bazel.clion.test.catch:bazel-clion-test-catch",
    "//CIDR/cidr-execution",
    "@community//libraries/rd/core",
    "@community//libraries/rd/framework",
    "@community//platform/execution-impl",
    "@community//platform/consoleView",
    "@community//platform/core-ui",
    "@community//platform/util:util-ui",
    "@community//platform/editor-ui-api:editor-ui",
    "//CIDR/clion-test-google/core",
    "//CIDR/clion-test-catch/core",
    "@community//platform/scratch/plugin",
    "//CIDR/cidr-lang-base",
    "@community//platform/bazel-runfiles",
]

# The runtime dependencies of `:pluginTests.clion_test_lib`. They hold Radler and the Rider backend.
# Keep this list in sync with the `RUNTIME` dependencies of `intellij.bazel.pluginTests.clion.iml`.
CC_TEST_RUNTIME_DEPS = [
    # do not sort
    "//CIDR/clion-radler",
    "//CIDR/clion-runFile/nova",
    "//CIDR/clion-radler/testFramework/junit5",
    "//rider/rdclient-dotnet",
    "//rider/model/generated",
    "//CIDR/clion-radler/testing",
    "//CIDR/clion-radler/core",
    "//CIDR/clion-test-google/nova",
    "//CIDR/clion-test-google",
    "//CIDR/clion-test-catch/nova",
    "//CIDR/clion-test-catch",
]

def _check_compile_deps(owner, deps):
    """Fails if a compile dependency is in a runtime-only package."""
    for dep in deps:
        for package in _RUNTIME_ONLY_PACKAGES:
            if dep.startswith(package):
                fail("%s must not compile against %s. Radler and Rider are runtime dependencies only." % (owner, dep))

def clion_plugin_test(name, srcs, data = [], env = {}, jvm_flags = [], gutter = False, **kwargs):
    """Declares a dev-build test target for Kotlin files in `tests/`.

    The target runs the tests of `srcs` in a dev build of IntelliJ IDEA Ultimate, all of them in one JVM.
    `:pluginTests.clion_test_lib` compiles all the files of `tests/`, because the dev build loads the tests from the
    jar of the test module. A class name filter selects the classes of `srcs` and their nested classes.

    Args:
        name: The name of the test target.
        srcs: The Kotlin files in `tests/`, for example `tests/CcCoptsTest.kt`.
        data: The additional runtime data of the test.
        env: The environment of the test.
        jvm_flags: The additional JVM flags of the test.
        gutter: Whether a run gutter in a file of `tests/` runs this target. Set it on one target only: the gutter
            offers each target that has it, and the class name filter of another target drops the test.
    """

    _check_compile_deps("CC_TEST_DEPS", CC_TEST_DEPS)

    classes = []
    for src in srcs:
        if not src.startswith(_TESTS_DIR) or not src.endswith(".kt"):
            fail("%s: a test must be a Kotlin file in %s: %s" % (name, _TESTS_DIR, src))
        classes.append(src.removeprefix(_TESTS_DIR).removesuffix(".kt"))
    class_name_pattern = _TEST_PACKAGE.replace(".", "\\.") + "(" + "|".join(classes) + ")(\\W.*)?"

    idea_dev_test(
        name = name,
        test_module = _TEST_MODULE,
        test_library = ":pluginTests.clion_test_lib" if gutter else None,
        additional_modules = CC_TEST_ADDITIONAL_MODULES,
        # the dev build takes the jars of IntelliJ IDEA Ultimate, of the plugins and of the tests, not every target
        product = "idea",
        # `intellij.platform.testFramework.xml` names `intellij.platform.testFramework.impl`, which no `.iml` reaches
        product_test_deps = [":pluginTests.clion_test_lib", "@community//platform/testFramework/impl"],
        data = all_test_dep_targets + data,
        env = {"JB_TEST_JUNIT5_FILTERS": "include-classname=" + class_name_pattern} | env,
        # a local caller can name a Rider backend outside the checkout
        env_inherit = ["RESHARPER_HOST_BIN"],
        jvm_flags = [_SKIP_BUILD_STEPS_FLAG] + jvm_flags,
        **kwargs
    )
