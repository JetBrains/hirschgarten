load("@rules_java//java:java_test.bzl", "java_test")
load(":wrapper.bzl", "wrapper_test")

java_test(
    name = "wrapped_test_inner",
    srcs = ["WrappedTest.java"],
    main_class = "test.WrappedTest",
    tags = ["manual"],
    use_testrunner = False,
)

wrapper_test(
    name = "wrapped_test",
    inner = ":wrapped_test_inner",
)
