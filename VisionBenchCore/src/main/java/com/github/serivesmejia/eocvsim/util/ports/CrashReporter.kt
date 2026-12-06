/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.util.ports

/**
 * Abstraction for reporting fatal startup/runtime crashes and instance-lock errors
 * without coupling the core engine to Swing dialogs.
 */
interface CrashReporter {
    fun reportCrash(crash: String, headerText: String? = null)
    fun showInstanceAlreadyRunning(message: String)
}
