package org.jetbrains.bazel.java.ui.gutters

import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiIdentifier
import com.intellij.psi.PsiMethod
import com.intellij.psi.impl.source.tree.LeafPsiElement
import com.intellij.psi.util.childrenOfType
import com.intellij.testFramework.ExtensionTestUtil
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.jetbrains.bazel.commons.RuleType
import org.jetbrains.bazel.commons.TargetKind
import org.jetbrains.bazel.intellij.JetBrainsTestFilterExtension
import org.jetbrains.bazel.intellij.JetBrainsTestRunner
import org.jetbrains.bazel.kotlin.ui.gutters.BazelKotlinRunConfigurationProducer
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.sync.JavaLanguageClass
import org.jetbrains.bazel.test.framework.BazelTestApplication
import org.jetbrains.bazel.test.framework.bazelCodeInsightFixture
import org.jetbrains.bazel.test.framework.testBazel
import org.jetbrains.bsp.protocol.BuildTargetInfo
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassBody
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.getChildOfType
import org.junit.jupiter.api.Test

@BazelTestApplication
class BazelJavaRunConfigurationProducerTest {
  private val myFixture by bazelCodeInsightFixture()

  private val mockTarget = BuildTargetInfo(
    Label.synthetic("mock"),
    TargetKind(
      kind = "java_test",
      ruleType = RuleType.TEST,
      languageClasses = setOf(JavaLanguageClass.JAVA),
    ),
  )

  private val jetBrainsTestRunnerTarget = BuildTargetInfo(
    Label.synthetic("mock-test"),
    TargetKind(
      kind = "java_test",
      ruleType = RuleType.TEST,
      languageClasses = setOf(JavaLanguageClass.JAVA),
    ),
    tags = listOf(JetBrainsTestRunner.TAG),
  )

  private val binaryTarget = BuildTargetInfo(
    Label.synthetic("mock-binary"),
    TargetKind(
      kind = "java_binary",
      ruleType = RuleType.BINARY,
      languageClasses = setOf(JavaLanguageClass.JAVA),
    ),
  )

  private fun CodeInsightTestFixture.getKotlinTestFile(): PsiFile =
    configureByText(
      "BspJVMRunLineMarkerContributorTestData.kt",
      """
      package org.jetbrains.bazel.ui.gutters

      import io.kotest.matchers.shouldBe
      
      class BspJVMRunLineMarkerContributorTestData() {
        fun `should add 1 plus 1`() {
          // given
          val one = 1
          val expectedResult = 2
          // when
          val result = one + one
          // then
          result shouldBe expectedResult
        }
      }
      """.trimMargin(),
    )

  @Test
  fun `should return single test filter for Kotlin test function`() {
    // given
    val testFile = myFixture.getKotlinTestFile()
    val psiElement = runReadActionBlocking {
      testFile
        .getChildOfType<KtClass>()
        ?.getChildOfType<KtClassBody>()
        ?.getChildOfType<KtNamedFunction>()
        ?.getChildOfType<LeafPsiElement>()
        ?.nextSibling
        ?.nextSibling
    }
    psiElement.shouldNotBeNull()
    val runConfigurationProducer = BazelKotlinRunConfigurationProducer()

    // when
    val result = runReadActionBlocking { runConfigurationProducer.getGutterAction(psiElement, mockTarget)?.testFilter }

    // then
    val expectedSingleTestFilter = "org.jetbrains.bazel.ui.gutters.BspJVMRunLineMarkerContributorTestData.should add 1 plus 1$"
    result shouldBe expectedSingleTestFilter
  }

  @Test
  fun `should return single test filter for Kotlin test class`() {
    // given
    val testFile = myFixture.getKotlinTestFile()
    val psiElement = runReadActionBlocking {
      testFile
        .getChildOfType<KtClass>()
        ?.getChildOfType<LeafPsiElement>()
        ?.nextSibling
        ?.nextSibling
    }
    psiElement.shouldNotBeNull()
    val runConfigurationProducer = BazelKotlinRunConfigurationProducer()

    // when
    val result = runReadActionBlocking { runConfigurationProducer.getGutterAction(psiElement, mockTarget)?.testFilter }

    // then
    val expectedSingleTestFilter = "org.jetbrains.bazel.ui.gutters.BspJVMRunLineMarkerContributorTestData"
    result shouldBe expectedSingleTestFilter
  }

  private fun CodeInsightTestFixture.getJavaTestFile(): PsiFile =
    configureByText(
      "BspJVMRunLineMarkerContributorTestData.java",
      """
      package org.jetbrains.bazel.ui.gutters;
      
      import org.junit.Test;
      
      public class BspJVMRunLineMarkerContributorTestData {
        @Test
        public void addOnePlusOne() {
          int one = 1;
          int result = one + one;
          assert(result == 2);
        }
      }
      """.trimMargin(),
    )

  @Test
  fun `should return single test filter for Java test function`() {
    // given
    val testFile = myFixture.getJavaTestFile()
    val psiElement = runReadActionBlocking {
      testFile
        .getChildOfType<PsiClass>()
        ?.getChildOfType<PsiMethod>()
        ?.getChildOfType<LeafPsiElement>()
        ?.nextSibling
        ?.nextSibling
        ?.nextSibling
    }
    psiElement.shouldNotBeNull()
    val runConfigurationProducer = BazelJavaRunConfigurationProducer()

    // when
    val result = runReadActionBlocking { runConfigurationProducer.getGutterAction(psiElement, mockTarget)?.testFilter }

    // then
    val expectedSingleTestFilter = "org.jetbrains.bazel.ui.gutters.BspJVMRunLineMarkerContributorTestData.addOnePlusOne$"
    result shouldBe expectedSingleTestFilter
  }

  @Test
  fun `should return FQN test filter for Java test class`() {
    // given
    val testFile = myFixture.getJavaTestFile()
    val psiElement = runReadActionBlocking {
      testFile
        .getChildOfType<PsiClass>()
        ?.getChildOfType<LeafPsiElement>()
        ?.nextSibling
        ?.nextSibling
        ?.nextSibling
    }
    psiElement.shouldNotBeNull()
    val runConfigurationProducer = BazelJavaRunConfigurationProducer()

    // when
    val result = runReadActionBlocking { runConfigurationProducer.getGutterAction(psiElement, mockTarget)?.testFilter }

    // then
    val expectedSingleTestFilter = "org.jetbrains.bazel.ui.gutters.BspJVMRunLineMarkerContributorTestData"
    result shouldBe expectedSingleTestFilter
  }

  @Test
  fun `should return gutter action for Java test function in a binary target`() {
    // given
    myFixture.getJavaTestFile()
    val psiElement = runReadActionBlocking { myFixture.findElementByText("addOnePlusOne", PsiMethod::class.java).childrenOfType<PsiIdentifier>().first() }
    val runConfigurationProducer = BazelJavaRunConfigurationProducer()

    // when
    val result = runReadActionBlocking { runConfigurationProducer.getGutterAction(psiElement, binaryTarget) }

    // then
    result.shouldNotBeNull()
  }

  private fun CodeInsightTestFixture.getJavaNestedTestFile(): PsiFile =
    configureByText(
      "OuterTest.java",
      """
      package com.example;

      import org.junit.Test;
      import org.junit.experimental.runners.Enclosed;
      import org.junit.runner.RunWith;
      
      @RunWith(Enclosed.class)
      public class OuterTest {
          public static class NestedTest {
              @Test
              public void nestedTest() {
                  assert(true);
              }
          }
      }
      """.trimMargin(),
    )

  @Test
  fun `should return FQN without $ for nested JUnit 4 test class`() {
    // given
    myFixture.getJavaNestedTestFile()
    val psiElement = runReadActionBlocking { myFixture.findElementByText("nestedTest", PsiMethod::class.java).childrenOfType<PsiIdentifier>().first() }
    val runConfigurationProducer = BazelJavaRunConfigurationProducer()

    // when
    val result = runReadActionBlocking { runConfigurationProducer.getGutterAction(psiElement, mockTarget)?.testFilter }

    // then
    val expectedSingleTestFilter = "com.example.OuterTest.NestedTest.nestedTest$"
    result shouldBe expectedSingleTestFilter
  }

  private fun registerJetBrainsTestRunner() =
    ExtensionTestUtil.maskExtensions(JvmTestFilterExtension.ep, listOf(JetBrainsTestFilterExtension()), myFixture.testBazel.disposable)

  @Test
  fun `should keep $ in a nested test class for the JetBrains test runner`() {
    // given
    registerJetBrainsTestRunner()
    myFixture.getJavaNestedTestFile()
    val psiElement = runReadActionBlocking { myFixture.findElementByText("NestedTest", PsiClass::class.java).childrenOfType<PsiIdentifier>().first() }
    val runConfigurationProducer = BazelJavaRunConfigurationProducer()

    // when
    val result = runReadActionBlocking { runConfigurationProducer.getGutterAction(psiElement, jetBrainsTestRunnerTarget)?.testFilter }

    // then
    // JB_TEST_FILTER selects the class by name, so the dollar of the JVM name has to survive. A dotted name
    // reaches `DiscoverySelectors.selectClass` as is and fails with a ClassNotFoundException.
    result shouldBe "com.example.OuterTest\$NestedTest"
  }

  @Test
  fun `should keep $ in a nested test method for the JetBrains test runner`() {
    // given
    registerJetBrainsTestRunner()
    myFixture.getJavaNestedTestFile()
    val psiElement = runReadActionBlocking { myFixture.findElementByText("nestedTest", PsiMethod::class.java).childrenOfType<PsiIdentifier>().first() }
    val runConfigurationProducer = BazelJavaRunConfigurationProducer()

    // when
    val result = runReadActionBlocking { runConfigurationProducer.getGutterAction(psiElement, jetBrainsTestRunnerTarget)?.testFilter }

    // then
    result shouldBe "com.example.OuterTest\$NestedTest:nestedTest:"
  }
}
