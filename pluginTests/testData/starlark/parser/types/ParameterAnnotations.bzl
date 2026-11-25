def f(a: int, b: str = "x", *args: list[int], c: int | None = None, **kwargs: dict[str, Any]) -> bool:
    pass

def g(*, a: int) -> None:
    pass

h = lambda x: x
