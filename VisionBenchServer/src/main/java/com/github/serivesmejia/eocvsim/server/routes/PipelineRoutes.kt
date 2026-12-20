/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.server.routes

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.pipeline.PipelineSource
import com.github.serivesmejia.eocvsim.util.ReflectUtil
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.qualcomm.robotcore.eventloop.opmode.OpMode
import io.javalin.Javalin
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named

class PipelineRoutes(
    private val mapper: ObjectMapper,
    private val buildStatusSnapshot: () -> Map<String, Any?>
) : ServerRoutes, KoinComponent {

    private val pipelineManager: PipelineManager by inject()
    private val onMainLoop: EventHandler by inject(named("onMainLoop"))

    override fun register(javalin: Javalin) {
        javalin.get("/api/status") { ctx ->
            ctx.json(buildStatusSnapshot())
        }

        javalin.get("/api/pipelines") { ctx ->
            ctx.json(
                mapOf(
                    "activeIndex" to pipelineManager.currentPipelineIndex,
                    "activeName" to pipelineManager.currentPipelineName,
                    "pipelines" to pipelineManager.pipelines.mapIndexedNotNull { idx, p ->
                        if (p.hidden || ReflectUtil.hasSuperclass(p.clazz, OpMode::class.java)) {
                            null
                        } else {
                            mapOf(
                                "index" to idx,
                                "name" to p.clazz.simpleName,
                                "fullName" to p.clazz.name,
                                "source" to p.source.name
                            )
                        }
                    }
                )
            )
        }

        javalin.post("/api/pipelines/select") { ctx ->
            val body = mapper.readTree(ctx.body())
            val index = if (body.has("index")) {
                body.get("index").asInt()
            } else if (body.has("name")) {
                val name = body.get("name").asText()
                val source = body.get("source")?.asText()?.let {
                    runCatching { PipelineSource.valueOf(it.uppercase()) }.getOrNull()
                }
                pipelineManager.pipelines.indexOfFirst {
                    (it.clazz.simpleName == name || it.clazz.name == name) && (source == null || it.source == source)
                }
            } else {
                -1
            }

            if (index !in pipelineManager.pipelines.indices) {
                ctx.status(404).json(mapOf("error" to "Pipeline not found"))
                return@post
            }

            onMainLoop.once {
                pipelineManager.changePipeline(index)
            }
            ctx.json(mapOf("ok" to true, "selectedIndex" to index))
        }

        javalin.post("/api/pipelines/pause") { ctx ->
            onMainLoop.once { pipelineManager.setPaused(true) }
            ctx.json(mapOf("ok" to true, "paused" to true))
        }

        javalin.post("/api/pipelines/resume") { ctx ->
            onMainLoop.once { pipelineManager.setPaused(false) }
            ctx.json(mapOf("ok" to true, "paused" to false))
        }
    }
}
