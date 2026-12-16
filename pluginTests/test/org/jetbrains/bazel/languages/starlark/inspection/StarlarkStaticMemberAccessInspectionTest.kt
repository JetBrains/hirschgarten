package org.jetbrains.bazel.languages.starlark.inspection

import org.jetbrains.bazel.languages.starlark.StarlarkBundle
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@BazelTestApplication
class StarlarkStaticMemberAccessInspectionTest {
  private val myFixture by bazelCodeInsightFixture()

  @BeforeEach
  fun beforeEach() {
    myFixture.addFileToProject("MODULE.bazel", "")
    myFixture.addFileToProject("BUILD", "")
    myFixture.enableInspections(StarlarkStaticMemberAccessInspection())
  }

  @Test
  fun `incorrect member access on local tuple literal should be highlighted`() {
    val description = StarlarkBundle.message("inspection.description.value.no.field.or.method", "items", "tuple", "append")
    val literalDescription = StarlarkBundle.message("inspection.description.value.no.field.or.method", "(1,)", "tuple", "append")

    myFixture.configureByText(
      "test.bzl",
      """
      items = (1,)
      <error descr="$description">items.append</error>({})
      callback = <error descr="$description">items.append</error>

      <error descr="$literalDescription">(1,).append</error>({})
      literal_callback = <error descr="$literalDescription">(1,).append</error>
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `incorrect member access on reassigned tuple should be highlighted`() {
    val description = StarlarkBundle.message("inspection.description.value.no.field.or.method", "items", "tuple", "append")

    myFixture.configureByText(
      "test.bzl",
      """
      def f():
          items = ()
          items = (1,)
          <error descr="$description">items.append</error>(2)
      f()
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `list member after tuple reassignment is valid`() {
    myFixture.configureByText(
      "test.bzl",
      """
      def f():
          items = ()
          items = []
          items.append(1)
          callback = items.append
          callback(2)
          return items
      f()
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `struct field after list reassignment is valid`() {
    myFixture.configureByText(
      "test.bzl",
      """
      def f():
          value = []
          value = struct(name = "ok")
          return value.name
      f()
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `string member after conditional reassignment is valid`() {
    myFixture.configureByText(
      "test.bzl",
      """
      def f(flag):
          value = None
          if flag:
              value = "ok"
              return value.upper()
          return ""
      f(True)
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `incorrect member access on local string literal should be highlighted`() {
    val description = StarlarkBundle.message("inspection.description.value.no.field.or.method", "text", "string", "append")
    val literalDescription = StarlarkBundle.message("inspection.description.value.no.field.or.method", "'abc'", "string", "append")

    myFixture.configureByText(
      "test.bzl",
      """
      text = 'abc'
      <error descr="$description">text.append</error>({})

      <error descr="$literalDescription">'abc'.append</error>({})
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `incorrect member access on local float literal should be highlighted`() {
    val description = StarlarkBundle.message("inspection.description.value.no.field.or.method", "number", "float", "append")
    val literalDescription = StarlarkBundle.message("inspection.description.value.no.field.or.method", "1.0", "float", "append")

    myFixture.configureByText(
      "test.bzl",
      """
      number = 1.0
      <error descr="$description">number.append</error>({})

      <error descr="$literalDescription">1.0.append</error>({})
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `incorrect member access on local boolean literal should be highlighted`() {
    val description = StarlarkBundle.message("inspection.description.value.no.field.or.method", "flag", "bool", "append")
    val literalDescription = StarlarkBundle.message("inspection.description.value.no.field.or.method", "True", "bool", "append")

    myFixture.configureByText(
      "test.bzl",
      """
      flag = True
      <error descr="$description">flag.append</error>({})

      <error descr="$literalDescription">True.append</error>({})
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `incorrect member access on local None literal should be highlighted`() {
    val description = StarlarkBundle.message("inspection.description.value.no.field.or.method", "value", "NoneType", "append")
    val literalDescription = StarlarkBundle.message("inspection.description.value.no.field.or.method", "None", "NoneType", "append")

    myFixture.configureByText(
      "test.bzl",
      """
      value = None
      <error descr="$description">value.append</error>({})

      <error descr="$literalDescription">None.append</error>({})
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `incorrect member access on local integer literal should be highlighted`() {
    val description = StarlarkBundle.message("inspection.description.value.no.field.or.method", "number", "int", "append")
    val literalDescription = StarlarkBundle.message("inspection.description.value.no.field.or.method", "(1)", "int", "append")

    myFixture.configureByText(
      "test.bzl",
      """
      number = 1
      <error descr="$description">number.append</error>(1)

      <error descr="$literalDescription">(1).append</error>(1)
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `incorrect member access on local dict literal should be highlighted`() {
    val description = StarlarkBundle.message("inspection.description.value.no.field.or.method", "data", "dict", "append")
    val literalDescription = StarlarkBundle.message("inspection.description.value.no.field.or.method", "{}", "dict", "append")

    myFixture.configureByText(
      "test.bzl",
      """
      data = {}
      <error descr="$description">data.append</error>(1)

      <error descr="$literalDescription">{}.append</error>(1)
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `incorrect member access on local list literal should be highlighted`() {
    val description = StarlarkBundle.message("inspection.description.value.no.field.or.method", "xs", "list", "update")
    val literalDescription = StarlarkBundle.message("inspection.description.value.no.field.or.method", "[]", "list", "update")
    val parenthesizedDescription = StarlarkBundle.message("inspection.description.value.no.field.or.method", "([1])", "list", "update")

    myFixture.configureByText(
      "test.bzl",
      """
      xs = []
      <error descr="$description">xs.update</error>({})

      <error descr="$literalDescription">[].update</error>({})
      <error descr="$parenthesizedDescription">([1]).update</error>({})
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `known member on local list literal should not be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      xs = []
      xs.append(1)
      xs.index(1)
      append = xs.append
      
      [1].append(2)
      [1].index(1)
      literal_append = [].append
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `known member on local dict literal should not be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      dict = {}
      dict.update({})
      dict.keys()      
      keys = dict.keys
      
      {}.update({})
      {}.keys()
      literal_keys = {}.keys
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `known member on local string literal should not be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      str = 'abc'
      str.upper()
      upper = str.upper

      'abc'.upper()
      literal_upper = 'abc'.upper
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `known member on local tuple literal should not be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      dict = {}
      dict.update({})
      dict.keys()      
      
      {}.update({})
      {}.keys()
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }


  @Test
  fun `member access on local dynamic value should not be highlighted`() {
    myFixture.configureByText(
      "test.bzl",
      """
      def make_items():
        return []

      items = make_items()

      items.append("x")
      items.unknown("x")
      callback = items.unknown
      
      make_items().unknown("x")
      literal_callback = make_items().unknown
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `incorrect member access on loaded integer literal should be highlighted`() {
    myFixture.addFileToProject(
      "literals.bzl",
      """
      number = 1
      """.trimIndent(),
    )

    val description = StarlarkBundle.message("inspection.description.value.no.field.or.method", "number", "int", "append")
    val descriptionAlias = StarlarkBundle.message("inspection.description.value.no.field.or.method", "_number", "int", "append")

    myFixture.configureByText(
      "test.bzl",
      """
      load(":literals.bzl", "number")
      load(":literals.bzl", _number="number")
      
      <error descr="$description">number.append</error>(1)
      <error descr="$descriptionAlias">_number.append</error>(1)
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `incorrect member access on loaded string literal should be highlighted`() {
    myFixture.addFileToProject(
      "literals.bzl",
      """
      text = "abc"
      """.trimIndent(),
    )

    val description = StarlarkBundle.message("inspection.description.value.no.field.or.method", "text", "string", "append")
    val descriptionAlias = StarlarkBundle.message("inspection.description.value.no.field.or.method", "_text", "string", "append")

    myFixture.configureByText(
      "test.bzl",
      """
      load(":literals.bzl", "text")
      load(":literals.bzl", _text="text")

      <error descr="$description">text.append</error>("x")
      <error descr="$descriptionAlias">_text.append</error>("x")
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `incorrect member access on loaded dict literal should be highlighted`() {
    myFixture.addFileToProject(
      "literals.bzl",
      """
      data = {}
      """.trimIndent(),
    )

    val description = StarlarkBundle.message("inspection.description.value.no.field.or.method", "data", "dict", "append")
    val descriptionAlias = StarlarkBundle.message("inspection.description.value.no.field.or.method", "_data", "dict", "append")

    myFixture.configureByText(
      "test.bzl",
      """
      load(":literals.bzl", "data")
      load(":literals.bzl", _data="data")

      <error descr="$description">data.append</error>(1)
      <error descr="$descriptionAlias">_data.append</error>(1)
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `incorrect member access on loaded list literal should be highlighted`() {
    myFixture.addFileToProject(
      "literals.bzl",
      """
      xs = []
      """.trimIndent(),
    )

    val description = StarlarkBundle.message("inspection.description.value.no.field.or.method", "xs", "list", "update")
    val descriptionAlias = StarlarkBundle.message("inspection.description.value.no.field.or.method", "_xs", "list", "update")

    myFixture.configureByText(
      "test.bzl",
      """
      load(":literals.bzl", "xs")
      load(":literals.bzl", _xs="xs")

      <error descr="$description">xs.update</error>({})
      <error descr="$descriptionAlias">_xs.update</error>({})
      
      callback = <error descr="$description">xs.update</error>
      alias_callback = <error descr="$descriptionAlias">_xs.update</error>
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `incorrect member access on loaded symbol from tuple unpacking with scalar value should be highlighted`() {
    myFixture.addFileToProject(
      "unpacking.bzl",
      """
      first, second = [1, 2]
      """.trimIndent(),
    )

    val description = StarlarkBundle.message("inspection.description.value.no.field.or.method", "first", "int", "append")
    val descriptionAlias = StarlarkBundle.message("inspection.description.value.no.field.or.method", "_first", "int", "append")

    myFixture.configureByText(
      "test.bzl",
      """
      load(":unpacking.bzl", "first")
      load(":unpacking.bzl", _first="first")

      <error descr="$description">first.append</error>(3)
      <error descr="$descriptionAlias">_first.append</error>(3)
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `known member on loaded list literal should not be highlighted`() {
    myFixture.addFileToProject(
      "literals.bzl",
      """
      xs = []
      """.trimIndent(),
    )

    myFixture.configureByText(
      "test.bzl",
      """
      load(":literals.bzl", "xs")
      load(":literals.bzl", _xs="xs")

      xs.index(1)
      _xs.index(1)
      
      callback = xs.append
      alias_callback = _xs.append
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `known member on loaded dict literal should not be highlighted`() {
    myFixture.addFileToProject(
      "literals.bzl",
      """
      data = {}
      """.trimIndent(),
    )

    myFixture.configureByText(
      "test.bzl",
      """
      load(":literals.bzl", "data")
      load(":literals.bzl", _data="data")

      data.get("x")
      data.keys()
      data.values()
      data.items()
      _data.get("x")
      _data.keys()
      _data.values()
      _data.items()
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `dynamic loaded value should not be highlighted`() {
    myFixture.addFileToProject(
      "dynamic.bzl",
      """
      def make_items():
        return []

      items = make_items()
      """.trimIndent(),
    )

    myFixture.configureByText(
      "test.bzl",
      """
      load(":dynamic.bzl", "items")
      load(":dynamic.bzl", _items="items")

      items.append("x")
      items.unknown("x")
      callback = items.unknown
      
      _items.append("x")
      _items.unknown("x")
      alias_callback = _items.unknown
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }

  @Test
  fun `local symbol shadowing loaded symbol should not be highlighted`() {
    myFixture.addFileToProject(
      "literals.bzl",
      """
      number = 1
      """.trimIndent(),
    )

    myFixture.configureByText(
      "test.bzl",
      """
      load(":literals.bzl", "number")
      load(":literals.bzl", _number="number")

      def func():
        number = struct(append = lambda value: value)
        number.append(1)
        callback = number.append
        
        _number = struct(append = lambda value: value)
        _number.append(1)
        alias_callback = _number.append

      func()
      """.trimIndent(),
    )

    myFixture.checkHighlighting(true, false, false)
  }
}
