/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.util.ports

import org.deltacv.common.util.loggerForThis

class HeadlessCrashReporter : CrashReporter {
    private val logger by loggerForThis()

    override fun reportCrash(crash: String, headerText: String?) {
        if (!headerText.isNullOrBlank()) {
            logger.error(headerText)
        }
        logger.error(crash)
        System.err.println(crash)
    }

    override fun showInstanceAlreadyRunning(message: String) {
        logger.error(message)
        System.err.println(message)
    }
}
