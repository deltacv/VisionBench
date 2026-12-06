/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.util.ports

import com.github.serivesmejia.eocvsim.plugin.output.PluginDialogSignal
import com.github.serivesmejia.eocvsim.plugin.output.PluginOutputHandler
import com.github.serivesmejia.eocvsim.util.event.ParamEventHandler
import org.deltacv.common.util.loggerForThis

class HeadlessPluginOutputHandler : PluginOutputHandler {
    private val logger by loggerForThis()

    override val onOutput = ParamEventHandler<String>("HeadlessPluginOutput-OnOutput")
    override val onDialogSignal = ParamEventHandler<PluginDialogSignal>("HeadlessPluginOutput-OnDialogSignal")

    override fun sendOutput(message: String) {
        logger.info(message.trimEnd())
        onOutput.run(message)
    }

    override fun sendDialogSignal(signal: PluginDialogSignal) {
        onDialogSignal.run(signal)
    }

    override suspend fun waitForContinuation(timeoutMillis: Long): Boolean = true

    override fun signalContinuation() {}
}
