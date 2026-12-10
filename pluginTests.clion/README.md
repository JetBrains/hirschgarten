### Prerequisites to run CLion tests locally:

Because running CLion tests require .NET framework and Rider backed, they are located in a separate module.

1) Install .NET framework:

https://dotnet.microsoft.com/en-us/download/dotnet/10.0

2) Compile Rider backend:
``` shell
./dotnet/Rider/compileBackend_Radler.cmd
```

### Running CLion tests from the command line

The `pluginTests.clion_test` target holds all the tests that CI runs, in one JVM. To run all the tests:
```bash
bazel test //plugins/bazel/pluginTests.clion:pluginTests.clion_test --test_env=RESHARPER_HOST_BIN="$(pwd)/dotnet/Bin.RiderBackend"
```

To debug the tests use `run` and pass `-- --debug`:
```bash
RESHARPER_HOST_BIN="$(pwd)/dotnet/Bin.RiderBackend" bazel run //plugins/bazel/pluginTests.clion:pluginTests.clion_test -- --debug
```

To filter tests add:
```bash
--test_env=JB_TEST_FILTER="fully qualified class name[:test name]"
```

### Running the project tests

The project tests sync a real open source project, for example Envoy or TensorFlow. They are in the JPS module `intellij.bazel.pluginTests.clion.projects`, in `projects/`.
All the project tests are in one `manual` target, and CI does not run it. A run gutter in the file of a project test runs that target with a test filter.
The first run downloads the archives of all the projects and builds the project of the test, so it takes a long time.

To run all the project tests:
```bash
bazel test //plugins/bazel/pluginTests.clion/projects:pluginTests.clion_project_test --test_env=RESHARPER_HOST_BIN="$(pwd)/dotnet/Bin.RiderBackend"
```

To run one project test, add a test filter:
```bash
bazel test //plugins/bazel/pluginTests.clion/projects:pluginTests.clion_project_test --test_filter=org.jetbrains.bazel.clion.TensorflowTest --test_env=RESHARPER_HOST_BIN="$(pwd)/dotnet/Bin.RiderBackend"
```

### Layout

The CLion tests run only with Bazel. The JPS module `intellij.bazel.pluginTests.clion` lets you edit them in a JPS project.
The generator does not write the targets of this module. `BUILD.bazel` skips its `build` and `test` sections.
When you change a dependency, change it in `intellij.bazel.pluginTests.clion.iml` and in `test_defs.bzl`.

- `tests/` holds the test files. `pluginTests.clion_test` runs every test class of the module, so a new test file there needs no other change, and CI runs it.
- A test that needs its own `data`, for example a real project, goes to `projects/tests/`. Add the archive of its project to the `data` of `pluginTests.clion_project_test` in that `BUILD.bazel`. A test that runs on one OS only gets a JUnit condition, like `WorkerdTest`. Its dependencies are in `intellij.bazel.pluginTests.clion.projects.iml` and in `CC_PROJECT_TEST_DEPS` of `test_defs.bzl`.
- `testFramework/` is the JPS module `intellij.bazel.pluginTests.clion.testFramework`. It holds the fixtures and assertions that both test modules share, and no test. `tests/` compiles into the `pluginTests.clion_test_lib` library, the target of the JPS module of the tests. The project test target does not depend on that library, so a run gutter in a file of `tests/` offers only `pluginTests.clion_test`.
- `test_defs.bzl` holds the `clion_plugin_test` and `clion_project_test` macros and the dependency lists of both modules.

Each test target runs in a dev build of IntelliJ IDEA Ultimate (`idea_dev_test`), with no class name filter.
- `extension.bzl` holds the `registry` module extension. It downloads the archives of real projects.
- `registry.MODULE.bazel` declares these projects. The root `MODULE.bazel` includes it.

To add a test for a real project, add a `github` or `archive` tag and a `bazel mod tidy` to update the `use_repo`.

On Windows msys2 (BAZEL_SH, needs to be set explicitly because some scripts in our repo overwrite it otherwise) and clang-cl (BAZEL_LLVM) are required and the following additional environment variables need to be set (copy this to your project view file):
```
  --test_env=BAZEL_SH=C:\msys64\usr\bin\bash.exe
  --test_env=BAZEL_LLVM 
  --test_env=USERPROFILE
  --test_env=LOCALAPPDATA
  --test_env=APPDATA
  --test_env=ProgramFiles
  --test_env=ProgramFiles(x86)
  --test_env=ProgramData
```