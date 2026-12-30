/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.eocvsim.plugin.api

import org.deltacv.eocvsim.plugin.EOCVSimPlugin

/**
 * Severity level for plugin notifications and toasts.
 */
enum class NotificationLevel {
    INFO,
    SUCCESS,
    WARNING,
    ERROR
}

/**
 * UI-agnostic notification and toast API exposed to plugins.
 *
 * In Server/Web mode, notifications are pushed to connected browser clients as toasts/alerts.
 * In Desktop mode, notifications are displayed by the Swing host UI.
 */
abstract class NotificationApi(owner: EOCVSimPlugin) : Api(owner) {

    /**
     * Shows a non-blocking toast notification.
     */
    abstract fun showToast(
        message: String,
        level: NotificationLevel = NotificationLevel.INFO,
        icon: ApiIcon? = null
    )

    /**
     * Shows an alert / prominent message to the user.
     */
    abstract fun showAlert(
        title: String,
        message: String,
        level: NotificationLevel = NotificationLevel.INFO,
        icon: ApiIcon? = null
    )
}
