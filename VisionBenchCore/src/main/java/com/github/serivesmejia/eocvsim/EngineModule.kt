/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim

import com.github.serivesmejia.eocvsim.config.ConfigManager
import com.github.serivesmejia.eocvsim.input.InputSourceInitializer
import com.github.serivesmejia.eocvsim.input.InputSourceManager
import com.github.serivesmejia.eocvsim.output.RecordingManager
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.pipeline.compiled.CompiledPipelineManager
import com.github.serivesmejia.eocvsim.plugin.output.PluginDialogSignal
import com.github.serivesmejia.eocvsim.plugin.output.PluginOutputHandler
import com.github.serivesmejia.eocvsim.recovery.RecoveryManager
import com.github.serivesmejia.eocvsim.tuner.TunerManager
import com.github.serivesmejia.eocvsim.util.InitClasspathScan
import com.github.serivesmejia.eocvsim.util.NotificationManager
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.util.orchestration.Orchestrable
import com.github.serivesmejia.eocvsim.util.orchestration.Orchestrator
import com.github.serivesmejia.eocvsim.util.ports.CrashReporter
import com.github.serivesmejia.eocvsim.util.ports.HeadlessCrashReporter
import com.github.serivesmejia.eocvsim.util.ports.HeadlessPluginOutputHandler
import com.github.serivesmejia.eocvsim.util.ports.HeadlessStartupHooks
import com.github.serivesmejia.eocvsim.util.ports.StartupHooks
import org.deltacv.eocvsim.plugin.api.EOCVSimApi
import com.github.serivesmejia.eocvsim.workspace.WorkspaceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import org.deltacv.common.pipeline.PipelineStatisticsCalculator
import org.deltacv.eocvsim.plugin.loader.PluginManager
import org.deltacv.vision.external.OffscreenSkiaOpenCvViewport
import org.koin.core.definition.KoinDefinition
import org.koin.core.qualifier.named
import org.koin.dsl.bind
import org.koin.dsl.module
import org.opencv.core.Size
import org.openftc.easyopencv.OpenCvViewport

val eocvSimEngineModule = module {
    single { PipelineStatisticsCalculator() }
    single { InitClasspathScan() }.bindOrchestrable()

    // global scope for launching coroutines within the app
    single { CoroutineScope(SupervisorJob() + Dispatchers.Default) }

    single { ConfigManager() }.bindOrchestrable()
    single { WorkspaceManager() }.bindOrchestrable()
    single { PipelineManager() }.bindOrchestrable()
    single { InputSourceManager() }.bindOrchestrable()
    single { InputSourceInitializer() }
    single { TunerManager() }.bindOrchestrable()
    single { PluginManager() }.bindOrchestrable()
    single { CompiledPipelineManager() }.bindOrchestrable()

    single { RecordingManager() }
    single { RecoveryManager() }
    single { NotificationManager() }

    single { EOCVSim() }

    single { Orchestrator(scope = get(), tasks = getAll<Orchestrable>(), name = "Main") }
    single(named("lifecycle")) { Channel<LifecycleSignal>(Channel.BUFFERED) }
    single(named("onCrash")) { EventHandler("OnCrash") }
    single(named("onMainLoop")) { EventHandler("OnMainLoop") }
    single(named("onInitFinished")) { EventHandler("OnInitFinished") }
}

val eocvSimHeadlessModule = module {
    single<OpenCvViewport> {
        OffscreenSkiaOpenCvViewport(
            Size(640.0, 480.0),
            "deltacv VisionBench v${BuildInfo.STANDARD_VERSION_STRING}"
        ).apply {
            init()
            setFpsMeterEnabled(false)
        }
    }
    single<PluginOutputHandler> { HeadlessPluginOutputHandler() }
    single<CrashReporter> { HeadlessCrashReporter() }
    single<StartupHooks> { HeadlessStartupHooks() }
    single { EOCVSimApi.RuntimeMode.HEADLESS }
}

fun <T : Orchestrable> KoinDefinition<out T>.bindOrchestrable() = this bind Orchestrable::class
