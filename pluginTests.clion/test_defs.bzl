load("@community//plugins/kotlin:kotlin_test_dependencies.bzl", "all_test_dep_targets")
load("//build:intellij_dev_ultimate.bzl", "idea_dev_test")

_TEST_MODULE = "intellij.bazel.pluginTests.clion"

_TEST_LIBRARY = "//plugins/bazel/pluginTests.clion:pluginTests.clion_test_lib"

_PROJECT_TEST_MODULE = "intellij.bazel.pluginTests.clion.projects"

_PROJECT_TEST_LIBRARY = "//plugins/bazel/pluginTests.clion/projects:projects_test_lib"

# The fixtures and assertions that both test modules share: `intellij.bazel.pluginTests.clion.testFramework`.
_CLION_TEST_FRAMEWORK = "//plugins/bazel/pluginTests.clion/testFramework"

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
    _CLION_TEST_FRAMEWORK,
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

# The compile dependencies of `:projects_test_lib`, in the order of the class path. Keep this list in sync with the
# `TEST` dependencies of `intellij.bazel.pluginTests.clion.projects.iml`.
CC_PROJECT_TEST_DEPS = [
    # do not sort
    _CLION_TEST_FRAMEWORK,
    "//plugins/bazel/pluginTests/testFramework",
    "@lib//:kotlin-stdlib",
    "//CIDR/cidr-projectModel",
    "//CIDR/cidr-psi-base",
    "@community//platform/core-api:core",
    "@community//platform/testFramework",
    "@community//platform/testFramework/junit5",
    "@community//libraries/assertj-core",
    "//plugins/bazel/intellij.bazel.commons:commons",
    "//plugins/bazel/intellij.bazel.backend:backend",
    "@community//libraries/junit6",
]

# The runtime dependencies of `:pluginTests.clion_test_lib` and `:projects_test_lib`. They hold Radler
# and the Rider backend. Keep this list in sync with the `RUNTIME` dependencies of both `.iml` files.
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

def _clion_dev_test(name, test_module, test_library, data, env, jvm_flags, **kwargs):
    """A dev-build test of IntelliJ IDEA Ultimate with the CLion plugins, for the tests of `test_module`.

    `test_library` compiles the tests of `test_module`. It is also the gutter edge of the test: a run gutter in a file of
    the library runs this target, and the runner selects the test with `--test_filter`.
    """
    idea_dev_test(
        name = name,
        test_module = test_module,
        test_library = test_library,
        additional_modules = CC_TEST_ADDITIONAL_MODULES,
        # the dev build takes the jars of IntelliJ IDEA Ultimate, of the plugins and of the tests, not every target
        product_jars_only = True,
        data = all_test_dep_targets + data,
        env = env,
        # a local caller can name a Rider backend outside the checkout
        env_inherit = ["RESHARPER_HOST_BIN"],
        jvm_flags = [_SKIP_BUILD_STEPS_FLAG] + jvm_flags,
        **kwargs
    )

def clion_plugin_test(name, data = [], env = {}, jvm_flags = [], **kwargs):
    """Declares the dev-build test target of all the tests of `intellij.bazel.pluginTests.clion`.

    The target runs every test class of `:pluginTests.clion_test_lib` in a dev build of IntelliJ IDEA Ultimate, in one
    JVM. A run gutter in a file of `tests/` runs this target.

    Args:
        name: The name of the test target.
        data: The additional runtime data of the test.
        env: The environment of the test.
        jvm_flags: The additional JVM flags of the test.
    """
    _check_compile_deps("CC_TEST_DEPS", CC_TEST_DEPS)
    _clion_dev_test(
        name = name,
        test_module = _TEST_MODULE,
        test_library = _TEST_LIBRARY,
        data = data,
        env = env,
        jvm_flags = jvm_flags,
        **kwargs
    )

def clion_project_test(name, data = [], env = {}, jvm_flags = [], **kwargs):
    """Declares the dev-build test target of all the tests of `intellij.bazel.pluginTests.clion.projects`.

    A project test syncs a real project, so `data` holds the archives of all the projects. The target runs every test
    class of `:projects_test_lib` in a dev build of IntelliJ IDEA Ultimate, in one JVM. A run gutter in a file of
    `projects/tests/` runs this target.

    Args:
        name: The name of the test target.
        data: The archives of the projects and the other runtime data of the tests.
        env: The environment of the test.
        jvm_flags: The additional JVM flags of the test.
    """
    _check_compile_deps("CC_PROJECT_TEST_DEPS", CC_PROJECT_TEST_DEPS)
    _clion_dev_test(
        name = name,
        test_module = _PROJECT_TEST_MODULE,
        test_library = _PROJECT_TEST_LIBRARY,
        data = data,
        env = env,
        jvm_flags = jvm_flags,
        **kwargs
    )
