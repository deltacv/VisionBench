/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.util.ports

import com.github.serivesmejia.eocvsim.util.event.EventHandler

/**
 * Optional lifecycle hooks invoked by [com.github.serivesmejia.eocvsim.EOCVSim.start]
 * so desktop UI (splash screen, welcome dialogs, selector panels) and headless/server mode
 * can customize startup without coupling the engine to Swing.
 */
interface StartupHooks {
    fun onBeforeInit(onCrash: EventHandler) {}
    fun awaitReady() {}
    fun onAfterInit() {}
    fun restartEntrypoint(): Class<*>? = null
}

class HeadlessStartupHooks : StartupHooks
