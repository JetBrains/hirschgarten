package org.jetbrains.bazel.run.config

import com.intellij.diagnostic.rethrowControlFlowException
import com.intellij.execution.BeforeRunTask
import com.intellij.execution.Executor
import com.intellij.execution.configurations.LocatableConfigurationBase
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.configurations.RunConfigurationWithSuppressedDefaultDebugAction
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.impl.statistics.FusAwareRunConfiguration
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.testframework.sm.runner.SMRunnerConsolePropertiesProvider
import com.intellij.execution.testframework.sm.runner.SMTRunnerConsoleProperties
import com.intellij.internal.statistic.eventLog.events.EventPair
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.NlsActions
import org.jdom.Element
import org.jetbrains.annotations.ApiStatus
import org.jetbrains.bazel.config.BazelPluginBundle.message
import org.jetbrains.bazel.fus.BazelRunConfigurationFusFields
import org.jetbrains.bazel.label.Label
import org.jetbrains.bazel.run.BazelRunHandler
import org.jetbrains.bazel.run.RunHandlerProvider
import org.jetbrains.bazel.run.synthetic.SyntheticRunTaskMarker
import org.jetbrains.bazel.run.test.BazelTestConsoleProperties
import org.jetbrains.bazel.target.getTargetInfo
import org.jetbrains.bazel.target.targetStorage

// Use BazelRunConfigurationType.createTemplateConfiguration(project) to create a new BazelRunConfiguration.
@ApiStatus.Internal
class BazelRunConfiguration internal constructor(
  private val project: Project,
  name: String,
  configurationType: BazelRunConfigurationType,
) : LocatableConfigurationBase<RunProfileState>(project, configurationType, name),
    RunConfigurationWithSuppressedDefaultDebugAction,
    SMRunnerConsolePropertiesProvider,
    FusAwareRunConfiguration {

  public override fun getOptions(): BazelRunConfigurationOptions = super.getOptions() as BazelRunConfigurationOptions

  private val bspOptions: BazelBspStateOptions
    get() = options.bspState

  var targets: List<Label> = emptyList()
    private set // private because we need to set the targets directly when running readExternal

  /** Target text from the editor, exactly as typed. Regenerated from the targets when the configuration loads at project open. */
  var targetListString: String = ""
    private set

  val doVisibilityCheck: Boolean
    get() = bspOptions.checkVisibility

  override fun checkConfiguration() {
    try {
      checkConfigurationUnsafe()
    } catch (e: RuntimeConfigurationError) {
      // rethrow configuration error
      throw e
    } catch (e: Throwable) {
      rethrowControlFlowException(e)
      // exception here can prevent project from loading
      logger.error("Error checking configuration", e)
    }
  }

  fun checkConfigurationUnsafe() {
    val utils = project.targetStorage
    val selectedTargets = targets.map {
      val target = utils.getTargetInfo(it) ?: return // skip validations when any target is missing
      if (!target.kind.isExecutable) throw RuntimeConfigurationError(message("runconfig.bazel.errors.target.not.executable", it))
      target
    }
    if (selectedTargets.isEmpty()) throw RuntimeConfigurationError(message("runconfig.bazel.errors.no.targets"))
    if (findForcedHandlerProvider() != null) return
    val providers = selectedTargets
      .mapTo(mutableSetOf()) { target ->
        RunHandlerProvider
          .getRunHandlerProvider(project, listOf(target))
        ?: throw RuntimeConfigurationError(message("runconfig.bazel.errors.target.not.supported", target.id))
      }
    if (providers.size > 1) {
      throw RuntimeConfigurationError(
        message("runconfig.bazel.errors.multiple.platform.targets", providers.joinToString(", ") { it.providedRunHandlerName }),
      )
    }
  }

  fun updateTargets(newTargets: List<Label>, runHandlerProvider: RunHandlerProvider? = null) {
    if (newTargets == targets) return
    targetListString = TargetListParser.createString(newTargets)
    updateTargetsAndHandler(newTargets, runHandlerProvider)
  }

  fun updateTargets(newTargetListString: String, runHandlerProvider: RunHandlerProvider? = null) {
    if (newTargetListString == targetListString) return
    val newTargets = TargetListParser.parseString(newTargetListString)
    targetListString = newTargetListString
    if (newTargets != targets) {
      updateTargetsAndHandler(newTargets, runHandlerProvider)
    }
  }

  private fun updateTargetsAndHandler(newTargets: List<Label>, runHandlerProvider: RunHandlerProvider?) {
    setTargetsAndOptions(newTargets)
    if (newTargets.isEmpty()) return
    // `updateHandler` might be called by the editor on each change. It must not fail, because it will spam with errors while editing
    // `RunHandlerProvider.getRunHandlerProviderOrNull` is used as a workaround
    val provider = runHandlerProvider ?: findForcedHandlerProvider() ?: RunHandlerProvider.getRunHandlerProviderOrNull(project, targets)
    if (provider == null) return
    updateHandlerIfDifferentProvider(provider)
  }

  /** Run handler manually chosen by the user in the run config editor */
  val forcedHandlerProviderId: String?
    get() = bspOptions.forcedHandlerProviderId

  fun updateForcedHandlerProvider(providerId: String?) {
    if (providerId == forcedHandlerProviderId) return
    updateBspOptions { forcedHandlerProviderId = providerId }
    val provider = findForcedHandlerProvider() ?: RunHandlerProvider.getRunHandlerProviderOrNull(project, targets) ?: return
    updateHandlerIfDifferentProvider(provider)
  }

  private fun findForcedHandlerProvider(): RunHandlerProvider? =
    forcedHandlerProviderId?.let { RunHandlerProvider.findRunHandlerProvider(it) }

  fun updateRunProvider(newTargets: List<Label>, runHandlerProvider: RunHandlerProvider) {
    setTargetsAndOptions(newTargets)
    targetListString = TargetListParser.createString(newTargets)
    updateHandler(runHandlerProvider)
  }

  fun disableVisibilityCheck() {
    updateBspOptions { checkVisibility = false }
  }

  private fun setTargetsAndOptions(newTargets: List<Label>) {
    targets = newTargets
    updateBspOptions { targets = newTargets.mapTo(mutableListOf()) { it.toString() } }
  }

  /** [BazelBspStateOptions] must not change in place, because a clone of the configuration shares the object. */
  private fun updateBspOptions(update: BazelBspStateOptions.() -> Unit) {
    val newState = BazelBspStateOptions()
    newState.copyFrom(bspOptions)
    newState.update()
    options.bspState = newState
  }

  var handlerProvider: RunHandlerProvider? = null
    private set

  var handler: BazelRunHandler? = null
    private set

  private fun updateHandlerIfDifferentProvider(newProvider: RunHandlerProvider) {
    if (newProvider::class.java == handlerProvider?.let { it::class.java }) return
    updateHandler(newProvider)
  }

  private fun updateHandler(newProvider: RunHandlerProvider) {
    val oldHandlerState = handler?.state?.let { state ->
      Element(HANDLER_STATE_TAG).also { state.writeExternal(it) }
    }
    handlerProvider = newProvider
    val newRunHandler = newProvider.createRunHandler(this)
    this.handler = newRunHandler
    updateBspOptions { handlerProviderId = newProvider.id }
    options.handlerState = newRunHandler.state
    if (oldHandlerState != null) {
      try {
        newRunHandler.state.readExternal(oldHandlerState)
      }
      catch (e: Exception) {
        logger.error("Failed to read BSP state", e)
      }
    }
  }

  override fun clone(): RunConfiguration {
    val result = super.clone() as BazelRunConfiguration
    // Deep-clone the handler to allow changing handler.state without changing the original configuration
    handlerProvider?.let {
      result.updateHandler(it)
    }
    return result
  }

  override fun getConfigurationEditor(): SettingsEditor<BazelRunConfiguration> = BazelRunConfigurationDynamicEditor(this)

  override fun getState(executor: Executor, environment: ExecutionEnvironment): RunProfileState? =
    handler?.getRunProfileState(executor, environment)

  override fun readExternal(element: Element) {
    super.readExternal(element)
    readBspState(element)
    // `super.readExternal` replaces the options, so attach the handler state to the new options
    options.handlerState = handler?.state
  }

  private fun readBspState(element: Element) {
    // the clone protects the stored element from changes during the handler state read
    val bspElement = element.getChild(BSP_STATE_TAG)?.clone() ?: return

    targets = bspOptions.targets.map { Label.parse(it) }
    targetListString = TargetListParser.createString(targets)

    // It should be possible to load the configuration before the project is synchronized,
    // so we can't access targets' data here. Instead, we have to use the stored provider ID.
    // TODO: is that true?
    val providerId = bspOptions.handlerProviderId
    if (providerId == null) {
      logger.warn("No handler provider ID found in run configuration")
      return
    }

    val provider = RunHandlerProvider.findRunHandlerProvider(providerId) ?: run {
      logger.warn("Failed to find run handler provider with ID $providerId")
      RunHandlerProvider.getRunHandlerProviderOrNull(project, this.targets) ?: return
    }
    updateHandlerIfDifferentProvider(provider)
    // TODO the above already reads
    val handlerStateElement = bspElement.getChild(HANDLER_STATE_TAG) ?: return
    try {
      handler?.state?.readExternal(handlerStateElement)
    }
    catch (e: Exception) {
      logger.error("Failed to read BSP state", e)
    }

    handler?.extensionsManager?.readExternal(this, element)
  }

  override fun writeExternal(element: Element) {
    super.writeExternal(element)
    val handler = handler ?: return
    val bspState = element.getChild(BSP_STATE_TAG) ?: Element(BSP_STATE_TAG).also { element.addContent(it) }
    val handlerState = Element(HANDLER_STATE_TAG)
    handler.state.writeExternal(handlerState)
    bspState.addContent(handlerState)
    handler.extensionsManager?.writeExternal(this, element)
  }

  /**
   * HACK
   * This method is called during deserialization of run tasks which happens AFTER the [BazelRunHandler]s are deserialized.
   * So if the Bazel plugin uses a new logic for creating before run tasks in a newer version inside one of the handlers,
   * it will be overruled by this deserialization unless we forcefully disable this.
   * @see setBeforeRunTasksFromHandler
   */
  override fun setBeforeRunTasks(value: List<BeforeRunTask<*>>) {
    val tasks = value.filter { it is SyntheticRunTaskMarker }
    if (tasks.isNotEmpty()) {
      super.setBeforeRunTasks(tasks)
    }
  }

  fun setBeforeRunTasksFromHandler(value: List<BeforeRunTask<*>>) {
    super.setBeforeRunTasks(value)
  }

  override fun createTestConsoleProperties(executor: Executor): SMTRunnerConsoleProperties =
    BazelTestConsoleProperties(this, executor)

  override fun suggestedName(): @NlsActions.ActionText String = targets.joinToString(" ")

  override fun getAdditionalUsageData(): List<EventPair<*>> = BazelRunConfigurationFusFields.usageData(handlerProvider)

  companion object {
    private const val BSP_STATE_TAG = "bsp-state"
    private const val HANDLER_STATE_TAG = "handler-state"

    private val logger: Logger = logger<BazelRunConfiguration>()

    // Used in BazelRerunFailedTestsAction
    val BAZEL_RUN_CONFIGURATION_KEY: Key<BazelRunConfiguration?> = Key.create<BazelRunConfiguration>("BAZEL_RUN_CONFIGURATION_KEY")

    fun get(environment: ExecutionEnvironment): BazelRunConfiguration =
      environment.getUserData(BAZEL_RUN_CONFIGURATION_KEY) ?: environment.runProfile as BazelRunConfiguration
  }
}
