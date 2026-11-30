package org.jetbrains.bazel.tests.combined

import com.intellij.driver.client.Remote

@Remote("com.intellij.openapi.vfs.VirtualFileManager")
interface VirtualFileManager {
  fun asyncRefresh(): Long
}
