/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.server.routes

import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import io.javalin.Javalin
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class WorkspaceRoutes : ServerRoutes, KoinComponent {

    private val pipelineManager: PipelineManager by inject()

    override fun register(javalin: Javalin) {
        javalin.post("/api/workspace/build") { ctx ->
            pipelineManager.compiledPipelineManager.asyncBuild()
            ctx.json(mapOf("ok" to true, "started" to true))
        }
    }
}
