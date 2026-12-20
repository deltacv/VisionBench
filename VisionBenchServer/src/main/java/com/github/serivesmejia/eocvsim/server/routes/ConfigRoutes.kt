/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.server.routes

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.serivesmejia.eocvsim.config.ConfigManager
import com.github.serivesmejia.eocvsim.pipeline.PipelineFps
import com.github.serivesmejia.eocvsim.pipeline.PipelineTimeout
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import io.javalin.Javalin
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import org.opencv.core.Size

class ConfigRoutes(
    private val mapper: ObjectMapper,
    private val broadcastEvent: (String, Any) -> Unit
) : ServerRoutes, KoinComponent {

    private val configManager: ConfigManager by inject()
    private val onMainLoop: EventHandler by inject(named("onMainLoop"))

    override fun register(javalin: Javalin) {
        javalin.get("/api/config") { ctx ->
            ctx.json(buildConfigPayload())
        }

        javalin.patch("/api/config") { ctx ->
            val body = mapper.readTree(ctx.body())
            val cfg = configManager.config

            onMainLoop.once {
                body.get("pauseOnImages")?.asBoolean()?.let { cfg.pauseOnImages = it }
                body.get("webcamOpenTimeoutSec")?.asDouble()?.let {
                    cfg.webcamOpenTimeoutSec = it.coerceIn(0.1, 60.0)
                }
                body.get("webcamNewFrameTimeoutSec")?.asDouble()?.let {
                    cfg.webcamNewFrameTimeoutSec = it.coerceIn(0.1, 60.0)
                }
                body.get("pipelineTimeout")?.asText()?.let { name ->
                    runCatching { PipelineTimeout.valueOf(name) }.getOrNull()?.let { cfg.pipelineTimeout = it }
                }
                body.get("pipelineMaxFps")?.asText()?.let { name ->
                    runCatching { PipelineFps.valueOf(name) }.getOrNull()?.let { cfg.pipelineMaxFps = it }
                }
                body.get("videoRecordingFps")?.asText()?.let { name ->
                    runCatching { PipelineFps.valueOf(name) }.getOrNull()?.let { cfg.videoRecordingFps = it }
                }
                body.get("videoRecordingSize")?.let { sizeNode ->
                    val w = sizeNode.get("width")?.asDouble()?.coerceAtLeast(16.0)
                    val h = sizeNode.get("height")?.asDouble()?.coerceAtLeast(16.0)
                    if (w != null && h != null) {
                        cfg.videoRecordingSize = Size(w, h)
                    }
                }
                body.get("autoAcceptSuperAccessOnTrusted")?.asBoolean()?.let {
                    cfg.autoAcceptSuperAccessOnTrusted = it
                }
                configManager.saveToFile()
                broadcastEvent("configUpdated", buildConfigPayload())
            }

            ctx.json(mapOf("ok" to true))
        }
    }

    fun buildConfigPayload(): Map<String, Any?> {
        val cfg = configManager.config
        return mapOf(
            "pauseOnImages" to cfg.pauseOnImages,
            "webcamOpenTimeoutSec" to cfg.webcamOpenTimeoutSec,
            "webcamNewFrameTimeoutSec" to cfg.webcamNewFrameTimeoutSec,
            "pipelineTimeout" to cfg.pipelineTimeout.name,
            "pipelineMaxFps" to cfg.pipelineMaxFps.name,
            "videoRecordingSize" to mapOf(
                "width" to cfg.videoRecordingSize.width.toInt(),
                "height" to cfg.videoRecordingSize.height.toInt()
            ),
            "videoRecordingFps" to cfg.videoRecordingFps.name,
            "autoAcceptSuperAccessOnTrusted" to cfg.autoAcceptSuperAccessOnTrusted,
            "workspacePath" to cfg.workspacePath,
            "options" to mapOf(
                "pipelineFps" to PipelineFps.entries.map { mapOf("name" to it.name, "label" to it.coolName) },
                "pipelineTimeout" to PipelineTimeout.entries.map { mapOf("name" to it.name, "label" to it.coolName) }
            )
        )
    }
}
