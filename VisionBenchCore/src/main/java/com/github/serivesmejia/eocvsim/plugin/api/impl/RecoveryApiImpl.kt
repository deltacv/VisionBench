/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.plugin.api.impl

import com.github.serivesmejia.eocvsim.recovery.RecoveryManager
import org.deltacv.eocvsim.plugin.EOCVSimPlugin
import org.deltacv.eocvsim.plugin.api.RecoveryApi
import org.deltacv.eocvsim.plugin.api.RecoveryEntry
import org.deltacv.eocvsim.plugin.api.RecoveryHandler

class RecoveryApiImpl(
    owner: EOCVSimPlugin,
    private val recoveryManager: RecoveryManager
) : RecoveryApi(owner) {

    private val pluginNamespace: String = runCatching {
        owner.context.loader.pluginInfo.namespace
    }.getOrElse {
        owner::class.java.packageName.ifBlank { owner::class.java.name }
    }

    override fun recordSnapshot(
        originalPath: String,
        label: String,
        contentHash: String,
        payload: String
    ) = apiImpl {
        recoveryManager.recordSnapshot(
            ownerNamespace = pluginNamespace,
            originalPath = originalPath,
            label = label,
            contentHash = contentHash,
            payload = payload
        )
    }

    override fun clearSnapshot(originalPath: String) = apiImpl {
        recoveryManager.clearSnapshot(pluginNamespace, originalPath)
    }

    override fun clearAllSnapshots() = apiImpl {
        recoveryManager.clearAllForOwner(pluginNamespace)
    }

    override fun listPendingRecoveries(): List<RecoveryEntry> = apiImpl {
        recoveryManager.scanPending().filter { it.ownerNamespace == pluginNamespace }
    }

    override fun registerHandler(handler: RecoveryHandler) = apiImpl {
        recoveryManager.registerHandler(pluginNamespace, handler)
    }

    override fun disableApi() {
        recoveryManager.unregisterHandler(pluginNamespace)
    }
}
