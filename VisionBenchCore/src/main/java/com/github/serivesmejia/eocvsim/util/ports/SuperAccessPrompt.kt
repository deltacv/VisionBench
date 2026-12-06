/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.util.ports

/**
 * Policy governing how new SuperAccess elevation requests are handled when running
 * without an interactive desktop UI.
 */
enum class SuperAccessPolicy {
    DENY,
    TRUSTED,
    ALLOW_ALL,
    INTERACTIVE
}

/**
 * Headless-safe abstraction for prompting or resolving a SuperAccess request.
 */
interface SuperAccessPrompt {
    fun requestAccess(pluginPath: String, reason: String, callback: (Boolean) -> Unit)
}
