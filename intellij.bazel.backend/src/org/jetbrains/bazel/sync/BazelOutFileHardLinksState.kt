package org.jetbrains.bazel.sync

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import org.jetbrains.annotations.ApiStatus

@Service(Service.Level.PROJECT)
@ApiStatus.Internal
class BazelOutFileHardLinksState {
  @Volatile
  var allHardLinksCreatedSuccessfully: Boolean = true

  companion object {
    fun getInstance(project: Project): BazelOutFileHardLinksState = project.service()
  }
}
