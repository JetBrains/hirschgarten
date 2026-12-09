def _gen_go_file_impl(ctx):
    out = ctx.actions.declare_file(ctx.attr.file)
    ctx.actions.write(out, ctx.attr.text)
    return [DefaultInfo(files = depset([out]))]

gen_go_file = rule(
    implementation = _gen_go_file_impl,
    attrs = {
        "file": attr.string(mandatory = True),
        "text": attr.string(mandatory = True),
    },
)
