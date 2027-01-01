/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.plugin

import com.github.serivesmejia.eocvsim.util.ports.WebProxyRegistry
import org.deltacv.eocvsim.plugin.api.PluginProxyHandle
import org.deltacv.eocvsim.plugin.api.PluginProxyTarget
import java.util.concurrent.ConcurrentHashMap

/**
 * In-memory [WebProxyRegistry] for [com.github.serivesmejia.eocvsim.EOCVSim] Desktop mode.
 * Allows plugins to register [PluginProxyTarget] endpoints without binding network ports.
 */
class DesktopWebProxyRegistry : WebProxyRegistry {

    private data class Entry(
        val pluginId: String,
        val target: PluginProxyTarget
    )

    private val entries = ConcurrentHashMap<String, Entry>()

    override fun register(pluginId: String, target: PluginProxyTarget): PluginProxyHandle {
        val key = "$pluginId/${target.id}"
        val basePath = "/plugin/$pluginId/${target.id}/"
        val wsPath = if (target.wsHandler != null) "${basePath}ws" else null
        entries[key] = Entry(pluginId, target)

        return object : PluginProxyHandle {
            override val basePath: String = basePath
            override val wsPath: String? = wsPath
            override fun close() {
                entries.remove(key)
            }
        }
    }

    override fun unregisterAll(pluginId: String) {
        entries.entries.removeIf { it.value.pluginId == pluginId }
    }

    fun findTarget(pluginId: String, id: String): PluginProxyTarget? =
        entries["$pluginId/$id"]?.target
}
