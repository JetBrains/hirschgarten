package org.jetbrains.bazel.server.bsp.managers

import com.intellij.aspect.lib.OutputGroups
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class RemoteDownloadOverrideTest {
  private val info = listOf("--output_groups=" + OutputGroups.INFO.groupName, "--norun_validations")
  private val infoAndBuild = listOf("--output_groups=" + OutputGroups.INFO.groupName + "," + OutputGroups.BUILD.groupName, "--norun_validations")
  private val build = listOf("--output_groups=" + OutputGroups.BUILD.groupName, "--norun_validations")

  @Test
  fun `info-only build downloads all outputs`() {
    remoteDownloadOverride(info) shouldBe listOf("--remote_download_outputs=all")
    remoteDownloadOverride(info + "--remote_download_outputs=minimal") shouldBe listOf("--remote_download_outputs=all")
    remoteDownloadOverride(info + "--remote_download_outputs=toplevel") shouldBe listOf("--remote_download_outputs=all")
  }

  @Test
  fun `output groups from the project view count`() {
    remoteDownloadOverride(info + "--output_groups=+intellij-build").shouldBeEmpty()
    remoteDownloadOverride(info + "--output_groups=extra" + "--remote_download_outputs=minimal") shouldBe
      listOf("--remote_download_outputs=toplevel")
    remoteDownloadOverride(infoAndBuild + "--output_groups=-intellij-build") shouldBe listOf("--remote_download_outputs=all")
  }

  @Test
  fun `validations of the project view count`() {
    remoteDownloadOverride(info + "--run_validations").shouldBeEmpty()
  }

  @Test
  fun `build with other output groups raises minimal to toplevel`() {
    remoteDownloadOverride(infoAndBuild + "--remote_download_outputs=minimal") shouldBe
      listOf("--remote_download_outputs=toplevel")
    remoteDownloadOverride(build + "--remote_download_outputs=minimal") shouldBe
      listOf("--remote_download_outputs=toplevel")
  }

  @Test
  fun `build with other output groups keeps toplevel, all, and the default`() {
    remoteDownloadOverride(infoAndBuild).shouldBeEmpty()
    remoteDownloadOverride(infoAndBuild + "--remote_download_outputs=toplevel").shouldBeEmpty()
    remoteDownloadOverride(infoAndBuild + "--remote_download_outputs=all").shouldBeEmpty()
  }

  @Test
  fun `last remote_download_outputs option wins`() {
    remoteDownloadOverride(infoAndBuild + "--remote_download_outputs=minimal" + "--remote_download_outputs=all").shouldBeEmpty()
    remoteDownloadOverride(infoAndBuild + "--remote_download_outputs=all" + "--remote_download_outputs=minimal") shouldBe
      listOf("--remote_download_outputs=toplevel")
  }
}