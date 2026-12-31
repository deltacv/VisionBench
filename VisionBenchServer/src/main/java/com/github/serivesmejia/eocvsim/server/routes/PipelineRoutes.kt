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
import org.deltacv.eocvsim.plugin.api.WorkspaceActionResult
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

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
                            val act = pipelineManager.getPipelineAction(p.clazz)
                            mapOf(
                                "index" to idx,
                                "name" to p.clazz.simpleName,
                                "fullName" to p.clazz.name,
                                "source" to p.source.name,
                                "action" to act?.let {
                                    mapOf(
                                        "label" to it.label,
                                        "icon" to it.apiIcon?.id,
                                        "tooltip" to it.tooltip,
                                        "confirmMessage" to it.confirmMessage,
                                        "destructive" to it.destructive,
                                        "submitLabel" to it.submitLabel,
                                        "fields" to serializeActionFields(it.fields)
                                    )
                                }
                            )
                        }
                    }
                )
            )
        }

        javalin.post("/api/pipelines/select") { ctx ->
            val body = mapper.readTree(ctx.body())
            val requestedIndex = if (body.has("index")) body.get("index").asInt() else null
            val requestedName = if (body.has("name")) body.get("name").asText() else null
            val requestedSource = body.get("source")?.asText()?.let {
                runCatching { PipelineSource.valueOf(it.uppercase()) }.getOrNull()
            }

            val resultFuture = CompletableFuture<Pair<Int, Map<String, Any?>>>()
            onMainLoop.once {
                val ctrl = pipelineManager.activeControlInfo
                if (ctrl != null) {
                    resultFuture.complete(
                        409 to mapOf(
                            "error" to "Pipeline is controlled by ${ctrl.ownerLabel} (${ctrl.reason})",
                            "control" to ctrl
                        )
                    )
                    return@once
                }

                val index = requestedIndex ?: if (requestedName != null) {
                    pipelineManager.pipelines.indexOfFirst {
                        (it.clazz.simpleName == requestedName || it.clazz.name == requestedName) &&
                            (requestedSource == null || it.source == requestedSource)
                    }
                } else {
                    -1
                }

                if (index !in pipelineManager.pipelines.indices) {
                    resultFuture.complete(404 to mapOf("error" to "Pipeline not found"))
                    return@once
                }

                pipelineManager.changePipeline(index)
                resultFuture.complete(200 to mapOf("ok" to true, "selectedIndex" to index))
            }

            try {
                val (status, payload) = resultFuture.get(5, TimeUnit.SECONDS)
                ctx.status(status).json(payload)
            } catch (_: TimeoutException) {
                ctx.status(504).json(mapOf("error" to "Timed out waiting for main loop"))
            }
        }

        javalin.post("/api/pipelines/pause") { ctx ->
            onMainLoop.once { pipelineManager.setPaused(true) }
            ctx.json(mapOf("ok" to true, "paused" to true))
        }

        javalin.post("/api/pipelines/resume") { ctx ->
            onMainLoop.once { pipelineManager.setPaused(false) }
            ctx.json(mapOf("ok" to true, "paused" to false))
        }

        javalin.post("/api/pipelines/control/release") { ctx ->
            val ctrl = pipelineManager.activeControlInfo
            if (ctrl != null && !ctrl.canRelease) {
                ctx.status(403).json(
                    mapOf(
                        "error" to "Pipeline control lease held by ${ctrl.ownerLabel} cannot be released externally",
                        "control" to ctrl
                    )
                )
                return@post
            }
            val released = pipelineManager.releaseControl(invokeCallback = true)
            ctx.json(mapOf("ok" to true, "released" to released))
        }

        javalin.post("/api/pipelines/action") { ctx ->
            val (indexStr, inputsNode) = extractActionRequest(ctx, mapper)
            val index = indexStr.toIntOrNull() ?: -1
            val pipelineData = pipelineManager.pipelines.getOrNull(index)
            if (pipelineData == null) {
                ctx.status(404).json(mapOf("error" to "Pipeline not found"))
                return@post
            }
            val action = pipelineManager.getPipelineAction(pipelineData.clazz)
            if (action == null) {
                ctx.status(404).json(mapOf("error" to "No contextual action registered for this pipeline"))
                return@post
            }

            if (action.fields.isEmpty() && action.onSubmit == null) {
                action.onAction()
                ctx.json(mapOf("ok" to true))
                return@post
            }

            val (typedInputs, validationError) = parseAndValidateActionInputs(ctx, action.fields, inputsNode)
            if (validationError != null || typedInputs == null) {
                ctx.status(400).json(mapOf("error" to (validationError ?: "Invalid inputs")))
                return@post
            }

            val result = try {
                action.onSubmit?.invoke(typedInputs) ?: run {
                    action.onAction()
                    WorkspaceActionResult(true)
                }
            } catch (e: Exception) {
                ctx.status(500).json(mapOf("error" to (e.message ?: "Action failed")))
                return@post
            }

            if (!result.success) {
                ctx.status(400).json(mapOf("ok" to false, "error" to (result.message ?: "Action failed")))
                return@post
            }

            ctx.json(mapOf("ok" to true, "message" to result.message, "openUrl" to result.openUrl))
        }
    }
}
