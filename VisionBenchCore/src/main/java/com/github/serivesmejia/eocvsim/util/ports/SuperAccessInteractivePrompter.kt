/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.util.ports

/**
 * SPI loaded via [java.util.ServiceLoader] in [org.deltacv.eocvsim.plugin.security.superaccess.SuperAccessDaemon]
 * when running in desktop interactive mode, keeping the core module free of Swing dependencies.
 */
interface SuperAccessInteractivePrompter {
    fun prompt(pluginName: String, warningHtml: String, untrusted: Boolean, callback: (Boolean) -> Unit)
}
