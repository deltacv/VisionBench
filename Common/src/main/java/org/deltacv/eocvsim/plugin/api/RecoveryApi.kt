/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.eocvsim.plugin.api

import org.deltacv.eocvsim.plugin.EOCVSimPlugin

/**
 * Snapshot of an unsaved buffer persisted for crash/session recovery.
 */
data class RecoveryEntry(
    val id: String,
    val ownerNamespace: String,
    val workspacePath: String,
    val originalPath: String,
    val label: String,
    val timestamp: Long,
    val contentHash: String,
    val payload: String
)

/**
 * Subsystem or plugin handler invoked when the user chooses to recover or discard
 * a pending [RecoveryEntry].
 */
interface RecoveryHandler {
    /**
     * Restores [entry]. Return `true` if recovery succeeded and the snapshot can be cleared.
     */
    fun onRecover(entry: RecoveryEntry): Boolean

    /**
     * Called when the user discards [entry].
     */
    fun onDiscard(entry: RecoveryEntry) {}
}

/**
 * Standardized, lazy crash/unsaved-state recovery API exposed to plugins and internal subsystems.
 *
 * The underlying out-of-process recovery daemon is started lazily only when [recordSnapshot]
 * is first called; listing or clearing existing snapshots on disk does not spawn it.
 */
abstract class RecoveryApi(owner: EOCVSimPlugin) : Api(owner) {

    /**
     * Records or updates an unsaved snapshot for [originalPath] in the active workspace.
     * Triggers lazy startup of the recovery daemon if not yet running.
     */
    abstract fun recordSnapshot(
        originalPath: String,
        label: String,
        contentHash: String,
        payload: String
    )

    /**
     * Removes any pending snapshot for [originalPath] in the active workspace.
     */
    abstract fun clearSnapshot(originalPath: String)

    /**
     * Removes all pending snapshots owned by this plugin in the active workspace.
     */
    abstract fun clearAllSnapshots()

    /**
     * Lists pending recovery entries owned by this plugin in the active workspace.
     */
    abstract fun listPendingRecoveries(): List<RecoveryEntry>

    /**
     * Registers the handler invoked when the host UI recovers or discards an entry owned by this plugin.
     */
    abstract fun registerHandler(handler: RecoveryHandler)

    inline fun registerHandler(
        crossinline onRecover: (RecoveryEntry) -> Boolean,
        crossinline onDiscard: (RecoveryEntry) -> Unit = {}
    ) {
        registerHandler(object : RecoveryHandler {
            override fun onRecover(entry: RecoveryEntry): Boolean = onRecover(entry)
            override fun onDiscard(entry: RecoveryEntry) = onDiscard(entry)
        })
    }
}
