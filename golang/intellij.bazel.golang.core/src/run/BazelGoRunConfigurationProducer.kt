package org.jetbrains.bazel.golang.run

import com.goide.GoConstants
import com.goide.execution.GoRunConfigurationProducerBase
import com.goide.execution.GoRunUtil
import com.goide.execution.testing.GoTestFinder
import com.goide.execution.testing.GoTestRunConfigurationProducerBase
import com.goide.psi.GoFunctionDeclaration
import com.goide.psi.GoFunctionOrMethodDeclaration
import com.intellij.psi.PsiElement
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.commons.RuleType
import org.jetbrains.bazel.ui.gutters.BazelRunConfigurationProducer
import org.jetbrains.bsp.protocol.BuildTargetInfo

/**
 * this impl is inspired by the OG impl [here](https://github.com/bazelbuild/intellij/blob/master/golang/src/com/google/idea/blaze/golang/run/producers/GoTestContextProvider.java)
 */
internal class BazelGoRunConfigurationProducer : BazelRunConfigurationProducer() {
  override fun getGutterAction(element: PsiElement, target: BuildTargetInfo): GutterAction? {
    if (element.isMainFunction()) return GutterAction()
    if (target.kind.ruleType != RuleType.TEST) return null
    if (!GoTestFinder.isTestFile(element.containingFile)) return null
    if (GoRunConfigurationProducerBase.isPackageContext(element)) return GutterAction()
    val function = GoTestFinder.findTestFunctionInContext(element) ?: return null
    val rawTestFilter = calculateRawTestFilterForElement(element, function)
    val testFilter = rawTestFilter?.let { regexifyTestFilter(it) } ?: return null
    return GutterAction(testFilter = testFilter, additionalLocationString = rawTestFilter)
  }
  private fun PsiElement.isMainFunction(): Boolean =
    GoRunUtil.isMainGoFile(this.containingFile) &&
      GoConstants.MAIN == (this.parent as? GoFunctionDeclaration)?.name

  /**
   * Given a code element, calculate the test filter we'd need to run exactly that element.
   * It takes into account nested tests.
   * Here is an example of the expected results of clicking on each section:
   * ```
   * func Test(t *testing.T) {                    // returns "Test"
   * t.Run("with_nested", func(t *testing.T) {  // returns "Test/with_nested"
   * t.Run("subtest", func(t *testing.T) {}) // returns "Test/with_nested/subtest"
   * })
   * }
   * ```
   * When a user clicks in the ">" button, we get pointed to the "Run" part of "t.Run".
   * We need to walk the tree up to see the function call that has the actual argument.
   *
   * This function doesn't worry about turning this filter into a regex which can be passed to --test_filter.
   * @see .regexifyTestFilter for converting this to a --test_filter value.
   *
   *
   * @param element: Element the user has clicked on.
   * @param enclosingFunction: Go function encompassing this test.
   * @return String representation of the proper test filter.
   */
  private fun calculateRawTestFilterForElement(element: PsiElement, enclosingFunction: GoFunctionOrMethodDeclaration): String? =
    if (element.parent.isEquivalentTo(enclosingFunction)) {
      enclosingFunction.name
    } else {
      GoTestRunConfigurationProducerBase.findSubTestInContext(element, enclosingFunction)
    }
}

@ApiStatus.Internal
fun regexifyTestFilter(text: String): String = "^${escapeRegexChars(text)}$"

private fun escapeRegexChars(name: String): String {
  val output = StringBuilder()
  for (c in name.toCharArray()) {
    if (isRegexCharNeedingEscaping(c)) {
      output.append("\\")
    }
    output.append(c)
  }
  return output.toString()
}

private fun isRegexCharNeedingEscaping(c: Char): Boolean {
  // Taken from https://cs.opensource.google/go/go/+/refs/tags/go1.21.4:src/regexp/regexp.go;l=720
  return c == '\\' ||
    c == '.' ||
    c == '+' ||
    c == '*' ||
    c == '?' ||
    c == '(' ||
    c == ')' ||
    c == '|' ||
    c == '[' ||
    c == ']' ||
    c == '{' ||
    c == '}' ||
    c == '^' ||
    c == '$'
}
