/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.util.ports

/**
 * Headless-safe abstraction for prompting or resolving a SuperAccess request.
 */
interface SuperAccessPrompt {
    fun requestAccess(pluginPath: String, reason: String, callback: (Boolean) -> Unit)
}

/**
 * Explicit Koin-bound configuration telling [org.deltacv.eocvsim.plugin.security.superaccess.SuperAccessDaemon]
 * how to present interactive SuperAccess prompts.
 */
sealed class SuperAccessPrompter {
    data object None : SuperAccessPrompter()
    data class Interactive(val className: String) : SuperAccessPrompter() {
        constructor(prompterClass: Class<out SuperAccessInteractivePrompter>) : this(prompterClass.name)
    }
    data object Http : SuperAccessPrompter()

    fun toDaemonArgs(): List<String> = when (this) {
        None -> listOf("none")
        is Interactive -> listOf("interactive", className)
        Http -> listOf("http")
    }

    companion object {
        fun fromDaemonArgs(args: List<String>): SuperAccessPrompter {
            val mode = args.getOrNull(0)?.lowercase()?.trim() ?: return None
            return when (mode) {
                "interactive" -> args.getOrNull(1)?.takeIf { it.isNotBlank() }?.let(::Interactive) ?: None
                "http" -> Http
                else -> None
            }
        }
    }
}
