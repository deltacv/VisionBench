/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.util.ports

import com.github.serivesmejia.eocvsim.plugin.output.PluginDialogSignal
import com.github.serivesmejia.eocvsim.plugin.output.PluginOutputHandler
import com.github.serivesmejia.eocvsim.util.event.ParamEventHandler
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.deltacv.common.util.loggerForThis

class HeadlessPluginOutputHandler : PluginOutputHandler {
    private val logger by loggerForThis()

    override val onOutput = ParamEventHandler<String>("HeadlessPluginOutput-OnOutput")
    override val onDialogSignal = ParamEventHandler<PluginDialogSignal>("HeadlessPluginOutput-OnDialogSignal")

    private val continuationLock = Any()
    private var continuationDeferred: CompletableDeferred<Boolean>? = null

    override fun sendOutput(message: String) {
        logger.info(message.trimEnd())
        onOutput.run(message)
    }

    override fun sendDialogSignal(signal: PluginDialogSignal) {
        onDialogSignal.run(signal)
    }

    override suspend fun waitForContinuation(timeoutMillis: Long): Boolean {
        val deferred = synchronized(continuationLock) {
            CompletableDeferred<Boolean>().also { continuationDeferred = it }
        }
        return if (timeoutMillis > 0L) {
            withTimeoutOrNull(timeoutMillis) { deferred.await() } ?: false
        } else {
            deferred.await()
        }
    }

    override fun signalContinuation() {
        synchronized(continuationLock) {
            continuationDeferred?.complete(true)
            continuationDeferred = null
        }
    }
}
