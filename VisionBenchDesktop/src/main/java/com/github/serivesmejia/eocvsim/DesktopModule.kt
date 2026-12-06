/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim

import com.github.serivesmejia.eocvsim.gui.DesktopStartupHooks
import com.github.serivesmejia.eocvsim.gui.DialogFactory
import com.github.serivesmejia.eocvsim.gui.SwingCrashReporter
import com.github.serivesmejia.eocvsim.gui.Visualizer
import com.github.serivesmejia.eocvsim.plugin.api.impl.VisualizerApiImpl
import com.github.serivesmejia.eocvsim.plugin.output.PluginOutputHandler
import com.github.serivesmejia.eocvsim.plugin.output.VisualPluginOutputHandler
import com.github.serivesmejia.eocvsim.util.ports.CrashReporter
import com.github.serivesmejia.eocvsim.util.ports.StartupHooks
import com.github.serivesmejia.eocvsim.util.ports.VisualizerApiProvider
import org.koin.dsl.module
import org.openftc.easyopencv.OpenCvViewport

val eocvSimDesktopModule = module {
    single { Visualizer() }.bindOrchestrable()
    single { DialogFactory() }
    single<OpenCvViewport> { get<Visualizer>().viewport }
    single<PluginOutputHandler> { VisualPluginOutputHandler() }
    single<CrashReporter> { SwingCrashReporter(get()) }
    single<StartupHooks> { DesktopStartupHooks() }
    single { VisualizerApiProvider { owner -> VisualizerApiImpl(owner, get()) } }
}

val eocvSimModule = module {
    includes(eocvSimEngineModule, eocvSimDesktopModule)
}
