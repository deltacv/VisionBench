/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim

import com.github.serivesmejia.eocvsim.gui.DesktopStartupHooks
import com.github.serivesmejia.eocvsim.gui.DialogFactory
import com.github.serivesmejia.eocvsim.gui.SwingCrashReporter
import com.github.serivesmejia.eocvsim.gui.SwingSuperAccessPrompter
import com.github.serivesmejia.eocvsim.gui.Visualizer
import com.github.serivesmejia.eocvsim.plugin.DesktopWebProxyRegistry
import com.github.serivesmejia.eocvsim.plugin.api.impl.VisualizerApiImpl
import com.github.serivesmejia.eocvsim.plugin.output.PluginOutputHandler
import com.github.serivesmejia.eocvsim.plugin.output.VisualPluginOutputHandler
import com.github.serivesmejia.eocvsim.util.ports.CrashReporter
import com.github.serivesmejia.eocvsim.util.ports.StartupHooks
import com.github.serivesmejia.eocvsim.util.ports.SuperAccessPrompter
import com.github.serivesmejia.eocvsim.util.ports.VisualizerApiProvider
import com.github.serivesmejia.eocvsim.util.ports.WebProxyRegistry
import org.deltacv.eocvsim.plugin.api.EOCVSimApi
import org.deltacv.vision.external.gui.SwingOpenCvViewport
import org.koin.dsl.bind
import org.koin.dsl.module
import org.opencv.core.Size
import org.openftc.easyopencv.OpenCvViewport

val eocvSimDesktopModule = module {
    single {
        val descriptor = "deltacv VisionBench v" + BuildInfo.STANDARD_VERSION_STRING + if (BuildInfo.IS_DEV) "-dev" else ""
        SwingOpenCvViewport(Size(1080.0, 720.0), descriptor)
    } bind OpenCvViewport::class
    single { Visualizer() }.bindOrchestrable()
    single { DialogFactory() }
    single<PluginOutputHandler> { VisualPluginOutputHandler() }
    single<CrashReporter> { SwingCrashReporter(get()) }
    single<StartupHooks> { DesktopStartupHooks() }
    single<SuperAccessPrompter> { SuperAccessPrompter.Interactive(SwingSuperAccessPrompter::class.java) }
    single { VisualizerApiProvider { owner -> VisualizerApiImpl(owner, get()) } }
    single<WebProxyRegistry> { DesktopWebProxyRegistry() }
    single { EOCVSimApi.RuntimeMode.DESKTOP }
}

val eocvSimModule = module {
    includes(eocvSimEngineModule, eocvSimDesktopModule)
}
