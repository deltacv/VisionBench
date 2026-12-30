/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.util

import com.github.serivesmejia.eocvsim.util.event.ParamEventHandler
import org.deltacv.eocvsim.plugin.api.ApiIcon
import org.deltacv.eocvsim.plugin.api.NotificationLevel

data class NotificationEvent(
    val kind: Kind,
    val title: String?,
    val message: String,
    val level: NotificationLevel,
    val iconId: String?,
    val ownerNamespace: String
) {
    enum class Kind {
        TOAST,
        ALERT
    }
}

class NotificationManager {

    val onNotification = ParamEventHandler<NotificationEvent>("NotificationManager-OnNotification")

    fun emitToast(
        ownerNamespace: String,
        message: String,
        level: NotificationLevel = NotificationLevel.INFO,
        icon: ApiIcon? = null
    ) {
        onNotification.run(
            NotificationEvent(
                kind = NotificationEvent.Kind.TOAST,
                title = null,
                message = message,
                level = level,
                iconId = icon?.id,
                ownerNamespace = ownerNamespace
            )
        )
    }

    fun emitAlert(
        ownerNamespace: String,
        title: String,
        message: String,
        level: NotificationLevel = NotificationLevel.INFO,
        icon: ApiIcon? = null
    ) {
        onNotification.run(
            NotificationEvent(
                kind = NotificationEvent.Kind.ALERT,
                title = title,
                message = message,
                level = level,
                iconId = icon?.id,
                ownerNamespace = ownerNamespace
            )
        )
    }
}
