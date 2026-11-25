type <weak_warning descr="Type alias \"Unused\" is never used">Unused</weak_warning> = int
type <weak_warning descr="Type alias \"_Private\" is never used">_Private</weak_warning> = int

def first[<weak_warning descr="Type parameter \"T\" is never used">T</weak_warning>](items):
    return items[0]

print(first([1]))