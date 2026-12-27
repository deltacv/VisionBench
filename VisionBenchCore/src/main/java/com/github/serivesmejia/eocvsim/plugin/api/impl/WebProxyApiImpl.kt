/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.plugin.api.impl

import com.github.serivesmejia.eocvsim.util.ports.WebProxyRegistry
import org.deltacv.eocvsim.plugin.EOCVSimPlugin
import org.deltacv.eocvsim.plugin.api.PluginProxyHandle
import org.deltacv.eocvsim.plugin.api.PluginProxyTarget
import org.deltacv.eocvsim.plugin.api.WebProxyApi

class WebProxyApiImpl(
    owner: EOCVSimPlugin,
    private val registry: WebProxyRegistry?
) : WebProxyApi(owner) {

    private val pluginSlug: String = runCatching {
        owner.context.loader.pluginInfo.namespace
    }.getOrElse {
        owner::class.java.packageName.ifBlank { ownerName }
    }
        .lowercase()
        .replace(Regex("[^a-z0-9._-]"), "-")
        .trim('-', '.')
        .ifEmpty { "plugin" }

    override val isSupported: Boolean by apiField { registry != null }

    override fun registerProxy(target: PluginProxyTarget): PluginProxyHandle = apiImpl {
        val reg = registry ?: throw UnsupportedOperationException(
            "WebProxyApi is not available in this runtime (requested by plugin $ownerName)"
        )
        reg.register(pluginSlug, target)
    }

    override fun disableApi() {
        registry?.unregisterAll(pluginSlug)
    }
}
