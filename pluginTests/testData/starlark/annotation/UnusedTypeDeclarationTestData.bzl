# Type declaration, then assignment and read
def declared_then_assigned():
    x: int
    x = 1
    return x

declared_then_assigned()

# Type declaration with no reads
def declared_unused():
    <weak_warning descr="Variable \"x\" is never used">x</weak_warning>: int

declared_unused()

# Type declaration and assignment with no reads
def declared_dead_store():
    <weak_warning descr="Variable \"x\" is never used">x</weak_warning>: int
    <weak_warning descr="Variable \"x\" is never used">x</weak_warning> = 1

declared_dead_store()

# Annotated assignment, then reassignment and read
def annotated_reassignment():
    x: int = 1
    x = 2
    return x

annotated_reassignment()

# Annotated assignment with no reads
def annotated_unused():
    <weak_warning descr="Variable \"x\" is never used">x</weak_warning>: int = 1

annotated_unused()

# Assignment, then type declaration and read
def assigned_then_declared():
    x = 1
    x: int
    return x

assigned_then_declared()
