/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.plugin.api.impl

import com.github.serivesmejia.eocvsim.EOCVSim
import com.github.serivesmejia.eocvsim.config.ConfigManager
import com.github.serivesmejia.eocvsim.input.InputSourceManager
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.recovery.RecoveryManager
import com.github.serivesmejia.eocvsim.tuner.TunerManager
import com.github.serivesmejia.eocvsim.util.NotificationManager
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.util.ports.VisualizerApiProvider
import com.github.serivesmejia.eocvsim.util.ports.WebProxyRegistry
import com.github.serivesmejia.eocvsim.workspace.WorkspaceManager
import org.deltacv.common.util.loggerForThis
import org.deltacv.eocvsim.plugin.EOCVSimPlugin
import org.deltacv.eocvsim.plugin.api.ConfigApi
import org.deltacv.eocvsim.plugin.api.EOCVSimApi
import org.deltacv.eocvsim.plugin.api.InputSourceManagerApi
import org.deltacv.eocvsim.plugin.api.NotificationApi
import org.deltacv.eocvsim.plugin.api.PipelineManagerApi
import org.deltacv.eocvsim.plugin.api.RecoveryApi
import org.deltacv.eocvsim.plugin.api.VariableTunerApi
import org.deltacv.eocvsim.plugin.api.VisualizerApi
import org.deltacv.eocvsim.plugin.api.WebProxyApi
import org.deltacv.eocvsim.plugin.api.WorkspaceApi
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named

class EOCVSimApiImpl(owner: EOCVSimPlugin) : EOCVSimApi(owner), KoinComponent {
    private val logger by loggerForThis()

    private val onMainUpdate: EventHandler by inject(named("onMainLoop"))
    private val inputSourceManager: InputSourceManager by inject()
    private val pipelineManager: PipelineManager by inject()
    private val tunerManager: TunerManager by inject()
    private val configManager: ConfigManager by inject()
    private val workspaceManager: WorkspaceManager by inject()
    private val recoveryManager: RecoveryManager by inject()
    private val notificationManager: NotificationManager by inject()
    private val hostRuntimeMode: RuntimeMode by inject()

    val internalEOCVSim: EOCVSim by inject()

    override val runtimeMode: RuntimeMode by apiField { hostRuntimeMode }

    override val mainLoopHook by apiField { EventHandlerHookApiImpl(owner, onMainUpdate) }

    override val visualizerApi: VisualizerApi by apiField {
        val provider = getKoin().getOrNull<VisualizerApiProvider>()
            ?: throw UnsupportedOperationException(
                "VisualizerApi is not available in headless/server mode (requested by plugin $ownerName)"
            )
        provider.create(owner)
    }
    override val inputSourceManagerApi: InputSourceManagerApi by apiField(InputSourceManagerApiImpl(owner, inputSourceManager))
    override val pipelineManagerApi: PipelineManagerApi by apiField(PipelineManagerApiImpl(owner, pipelineManager))
    override val variableTunerApi: VariableTunerApi by apiField(VariableTunerApiImpl(owner, tunerManager))
    override val configApi: ConfigApi by apiField(ConfigApiImpl(owner, configManager))
    override val workspaceApi: WorkspaceApi by apiField { WorkspaceApiImpl(owner, workspaceManager) }
    override val webProxyApi: WebProxyApi by apiField { WebProxyApiImpl(owner, getKoin().getOrNull<WebProxyRegistry>()) }
    override val recoveryApi: RecoveryApi by apiField { RecoveryApiImpl(owner, recoveryManager) }
    override val notificationApi: NotificationApi by apiField { NotificationApiImpl(owner, notificationManager) }

    override fun disableApi() {
        logger.info("API for {} says: \"ight, imma head out\"", ownerName)
    }
}
