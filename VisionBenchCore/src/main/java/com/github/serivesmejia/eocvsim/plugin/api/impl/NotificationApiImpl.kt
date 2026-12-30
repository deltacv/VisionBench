/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.plugin.api.impl

import com.github.serivesmejia.eocvsim.util.NotificationManager
import org.deltacv.eocvsim.plugin.EOCVSimPlugin
import org.deltacv.eocvsim.plugin.api.ApiIcon
import org.deltacv.eocvsim.plugin.api.NotificationApi
import org.deltacv.eocvsim.plugin.api.NotificationLevel

class NotificationApiImpl(
    owner: EOCVSimPlugin,
    private val notificationManager: NotificationManager
) : NotificationApi(owner) {

    private val pluginNamespace: String = runCatching {
        owner.context.loader.pluginInfo.namespace
    }.getOrElse {
        owner::class.java.packageName.ifBlank { owner::class.java.name }
    }

    override fun showToast(message: String, level: NotificationLevel, icon: ApiIcon?) = apiImpl {
        notificationManager.emitToast(pluginNamespace, message, level, icon)
    }

    override fun showAlert(
        title: String,
        message: String,
        level: NotificationLevel,
        icon: ApiIcon?
    ) = apiImpl {
        notificationManager.emitAlert(pluginNamespace, title, message, level, icon)
    }

    override fun disableApi() {}
}
