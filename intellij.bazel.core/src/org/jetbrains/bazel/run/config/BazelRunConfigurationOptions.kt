package org.jetbrains.bazel.run.config

import com.intellij.execution.configurations.LocatableRunConfigurationOptions
import com.intellij.openapi.components.BaseState
import com.intellij.util.xmlb.annotations.Attribute
import com.intellij.util.xmlb.annotations.Property
import com.intellij.util.xmlb.annotations.Tag
import com.intellij.util.xmlb.annotations.Transient
import com.intellij.util.xmlb.annotations.XCollection
import org.jetbrains.annotations.ApiStatus

/**
 * The persisted state of [BazelRunConfiguration]. The XML shape keeps the format of the former
 * hand-written externalization, so older plugin versions read the same files.
 */
@ApiStatus.Internal
class BazelRunConfigurationOptions : LocatableRunConfigurationOptions() {
  @get:Property(surroundWithTag = false)
  var bspState: BazelBspStateOptions by property(BazelBspStateOptions())

  /**
   * The state of the current run handler. Its class depends on the handler, so [BazelRunConfiguration]
   * serializes it by hand into the `handler-state` element. The property makes a change of the handler
   * state bump [getModificationCount].
   */
  @get:Transient
  var handlerState: BaseState? by property()
}

/**
 * The `bsp-state` element of a [BazelRunConfiguration].
 * Replace the whole object on a change. A clone of the configuration shares the object.
 */
@Tag("bsp-state")
@ApiStatus.Internal
class BazelBspStateOptions : BaseState() {
  @get:Property(surroundWithTag = false)
  @get:XCollection(elementName = "bsp-target", valueAttributeName = "")
  var targets: MutableList<String> by list()

  @get:Attribute("handler-provider-id")
  var handlerProviderId: String? by string()

  @get:Attribute("forced-handler-provider-id")
  var forcedHandlerProviderId: String? by string()

  @get:Attribute("check-visibility")
  var checkVisibility: Boolean by property(true)
}
