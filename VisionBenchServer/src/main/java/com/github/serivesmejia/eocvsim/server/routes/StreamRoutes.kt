/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.server.routes

import com.fasterxml.jackson.databind.ObjectMapper
import io.javalin.Javalin

class StreamRoutes(
    private val mapper: ObjectMapper,
    private val getOverlayEnabled: () -> Boolean,
    private val applyOverlayMode: (Boolean) -> Unit,
    private val broadcastStatus: () -> Unit
) : ServerRoutes {

    override fun register(javalin: Javalin) {
        javalin.post("/api/stream/overlay") { ctx ->
            val enabled = mapper.readTree(ctx.body()).get("enabled")?.asBoolean() ?: run {
                ctx.status(400).json(mapOf("error" to "Missing 'enabled' boolean"))
                return@post
            }
            applyOverlayMode(enabled)
            broadcastStatus()
            ctx.json(mapOf("ok" to true, "overlay" to getOverlayEnabled()))
        }
    }
}
