/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.util.ports

import org.deltacv.eocvsim.plugin.api.PluginProxyHandle
import org.deltacv.eocvsim.plugin.api.PluginProxyTarget

/**
 * Host-side registry implemented by VisionBenchServer to expose plugin localhost HTTP/WS
 * services under `/plugin/<pluginId>/<id>/`.
 */
interface WebProxyRegistry {
    fun register(pluginId: String, target: PluginProxyTarget): PluginProxyHandle
    fun unregisterAll(pluginId: String)
}
