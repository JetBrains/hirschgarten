def _wrapper_test_impl(ctx):
    inner = ctx.executable.inner
    extension = "." + inner.extension if inner.extension else ""
    executable = ctx.actions.declare_file(ctx.label.name + extension)
    ctx.actions.symlink(output = executable, target_file = inner, is_executable = True)
    return [DefaultInfo(
        executable = executable,
        runfiles = ctx.attr.inner[DefaultInfo].default_runfiles,
    )]

wrapper_test = rule(
    implementation = _wrapper_test_impl,
    attrs = {
        "inner": attr.label(mandatory = True, executable = True, cfg = "target"),
    },
    test = True,
)
