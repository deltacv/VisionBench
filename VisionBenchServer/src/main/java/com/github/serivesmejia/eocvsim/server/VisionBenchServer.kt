/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.server

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.serivesmejia.eocvsim.BuildInfo
import com.github.serivesmejia.eocvsim.input.InputSourceManager
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.pipeline.PipelineSource
import com.github.serivesmejia.eocvsim.tuner.TunableBoolean
import com.github.serivesmejia.eocvsim.tuner.TunableField
import com.github.serivesmejia.eocvsim.tuner.TunableNumber
import com.github.serivesmejia.eocvsim.tuner.TunableString
import com.github.serivesmejia.eocvsim.tuner.TunerManager
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import io.javalin.Javalin
import io.javalin.json.JavalinJackson
import io.javalin.websocket.WsContext
import org.deltacv.common.pipeline.PipelineStatisticsCalculator
import org.deltacv.common.util.loggerForThis
import org.deltacv.vision.external.OffscreenSkiaOpenCvViewport
import org.deltacv.vision.external.PipelineRenderHook
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import org.openftc.easyopencv.OpenCvViewport
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Embedded Javalin HTTP REST + WebSocket server for headless VisionBench pipeline processing.
 */
class VisionBenchServer(
    private val httpPort: Int = 5800,
    private val mjpegPort: Int = 1181,
    private val ntTeam: Int? = null,
    private val ntServer: String? = null,
    initialOverlayEnabled: Boolean = true
) : KoinComponent, AutoCloseable {

    private val logger by loggerForThis()

    private val pipelineManager: PipelineManager by inject()
    private val inputSourceManager: InputSourceManager by inject()
    private val tunerManager: TunerManager by inject()
    private val stats: PipelineStatisticsCalculator by inject()
    private val viewport: OpenCvViewport by inject()
    private val onMainLoop: EventHandler by inject(named("onMainLoop"))
    private val onInitFinished: EventHandler by inject(named("onInitFinished"))

    private val mapper = ObjectMapper()
    private val wsClients = CopyOnWriteArrayList<WsContext>()

    private var app: Javalin? = null
    private var matPoster: ServerMatPoster? = null
    private var ntBridge: NetworkTablesBridge? = null

    @Volatile
    var overlayEnabled: Boolean = initialOverlayEnabled
        private set

    fun start() {
        val javalin = Javalin.create { config ->
            config.showJavalinBanner = false
            config.jsonMapper(JavalinJackson(mapper, false))
            config.bundledPlugins.enableCors { cors ->
                cors.addRule { it.anyHost() }
            }
            if (javaClass.getResource("/web") != null) {
                config.staticFiles.add("/web")
            }
        }

        registerRoutes(javalin)
        registerWebSocket(javalin)
        subscribeEngineEvents()

        onInitFinished {
            val poster = ServerMatPoster(port = mjpegPort)
            matPoster = poster

            val vp = viewport
            if (vp is OffscreenSkiaOpenCvViewport) {
                vp.setFpsMeterEnabled(false)
                vp.setRenderHook(PipelineRenderHook)
            }
            applyOverlayMode(overlayEnabled)

            ntBridge = NetworkTablesBridge(teamNumber = ntTeam, serverAddress = ntServer).also { it.start() }

            javalin.start(httpPort)
            logger.info("VisionBenchServer HTTP/WS listening on port {} (MJPEG on port {}, overlay={})", httpPort, mjpegPort, overlayEnabled)
        }

        app = javalin
    }

    private fun registerRoutes(javalin: Javalin) {
        javalin.get("/api/status") { ctx ->
            ctx.json(buildStatusSnapshot())
        }

        javalin.get("/api/pipelines") { ctx ->
            ctx.json(
                mapOf(
                    "activeIndex" to pipelineManager.currentPipelineIndex,
                    "activeName" to pipelineManager.currentPipelineName,
                    "pipelines" to pipelineManager.pipelines.mapIndexed { idx, p ->
                        mapOf(
                            "index" to idx,
                            "name" to p.clazz.simpleName,
                            "fullName" to p.clazz.name,
                            "source" to p.source.name
                        )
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

        javalin.get("/api/sources") { ctx ->
            ctx.json(
                mapOf(
                    "active" to inputSourceManager.currentInputSource?.name,
                    "sources" to inputSourceManager.sources.keys.toList()
                )
            )
        }

        javalin.post("/api/sources/select") { ctx ->
            val name = mapper.readTree(ctx.body()).get("name")?.asText()
            if (name.isNullOrBlank() || !inputSourceManager.sources.containsKey(name)) {
                ctx.status(404).json(mapOf("error" to "Input source not found"))
                return@post
            }

            onMainLoop.once {
                inputSourceManager.setInputSource(name)
            }
            ctx.json(mapOf("ok" to true, "selected" to name))
        }

        javalin.get("/api/tunables") { ctx ->
            ctx.json(buildTunablesPayload())
        }

        javalin.patch("/api/tunables/{name}") { ctx ->
            val name = ctx.pathParam("name")
            val field = tunerManager.fields.find { it.fieldName == name }
            if (field == null) {
                ctx.status(404).json(mapOf("error" to "Tunable field '$name' not found"))
                return@patch
            }

            val body = mapper.readTree(ctx.body())
            val index = body.get("index")?.asInt() ?: 0
            val rawValue = body.get("value")?.asText() ?: run {
                ctx.status(400).json(mapOf("error" to "Missing 'value'"))
                return@patch
            }

            val tunableValue = field.tunableValues.getOrNull(index)
            if (tunableValue == null) {
                ctx.status(400).json(mapOf("error" to "Invalid tunable value index $index"))
                return@patch
            }

            onMainLoop.once {
                when (tunableValue) {
                    is TunableNumber -> tunableValue.setFromGui(rawValue.toDouble())
                    is TunableBoolean -> tunableValue.setFromGui(rawValue.toBoolean())
                    is TunableString -> tunableValue.setFromGui(rawValue)
                    else -> tunableValue.setAnyFromGui(rawValue)
                }
            }
            ctx.json(mapOf("ok" to true, "name" to name, "index" to index))
        }

        javalin.post("/api/workspace/build") { ctx ->
            pipelineManager.compiledPipelineManager.asyncBuild()
            ctx.json(mapOf("ok" to true, "started" to true))
        }

        javalin.post("/api/stream/overlay") { ctx ->
            val enabled = mapper.readTree(ctx.body()).get("enabled")?.asBoolean() ?: run {
                ctx.status(400).json(mapOf("error" to "Missing 'enabled' boolean"))
                return@post
            }
            applyOverlayMode(enabled)
            broadcastEvent("status", buildStatusSnapshot())
            ctx.json(mapOf("ok" to true, "overlay" to overlayEnabled))
        }
    }

    fun applyOverlayMode(enabled: Boolean) {
        overlayEnabled = enabled
        val poster = matPoster ?: return
        val vp = viewport
        if (vp is OffscreenSkiaOpenCvViewport) {
            if (enabled) {
                pipelineManager.pipelineOutputPosters.remove(poster)
                vp.attachOutputPoster(poster)
                vp.activate()
            } else {
                vp.detachOutputPoster(poster)
                vp.deactivate()
                if (!pipelineManager.pipelineOutputPosters.contains(poster)) {
                    pipelineManager.pipelineOutputPosters.add(poster)
                }
            }
        } else if (!pipelineManager.pipelineOutputPosters.contains(poster)) {
            pipelineManager.pipelineOutputPosters.add(poster)
        }
    }

    private fun registerWebSocket(javalin: Javalin) {
        javalin.ws("/ws") { ws ->
            ws.onConnect { ctx ->
                wsClients.add(ctx)
                ctx.send(
                    mapper.writeValueAsString(
                        mapOf(
                            "type" to "snapshot",
                            "status" to buildStatusSnapshot(),
                            "tunables" to buildTunablesPayload()
                        )
                    )
                )
            }
            ws.onClose { ctx ->
                wsClients.remove(ctx)
            }
        }
    }

    private var lastStatsBroadcastMs = 0L

    private fun subscribeEngineEvents() {
        pipelineManager.onPipelineChange {
            broadcastEvent("pipelineChange", mapOf(
                "index" to pipelineManager.currentPipelineIndex,
                "name" to pipelineManager.currentPipelineName
            ))
        }
        pipelineManager.onPause {
            broadcastEvent("status", buildStatusSnapshot())
        }
        pipelineManager.onResume {
            broadcastEvent("status", buildStatusSnapshot())
        }
        pipelineManager.onUpdate {
            val now = System.currentTimeMillis()
            if (wsClients.isNotEmpty() && now - lastStatsBroadcastMs >= 500) {
                lastStatsBroadcastMs = now
                broadcastEvent("status", buildStatusSnapshot())
            }
        }
        pipelineManager.onPipelineListRefresh {
            broadcastEvent("pipelineListRefresh", mapOf("count" to pipelineManager.pipelines.size))
        }
        pipelineManager.compiledPipelineManager.onBuildStart {
            broadcastEvent("buildStart", emptyMap<String, Any>())
        }
        pipelineManager.compiledPipelineManager.onBuildEnd {
            broadcastEvent("buildEnd", mapOf(
                "status" to pipelineManager.compiledPipelineManager.lastBuildResult?.status?.name,
                "output" to pipelineManager.compiledPipelineManager.lastBuildOutputMessage
            ))
        }
        tunerManager.onTunableFieldsUpdated {
            broadcastEvent("tunablesUpdated", mapOf("fields" to buildTunablesPayload()))
        }
        inputSourceManager.onInputSourceAdded {
            broadcastEvent("sourcesUpdated", mapOf("sources" to inputSourceManager.sources.keys.toList()))
        }
        inputSourceManager.onInputSourceRemoved {
            broadcastEvent("sourcesUpdated", mapOf("sources" to inputSourceManager.sources.keys.toList()))
        }
    }

    private fun broadcastEvent(type: String, payload: Any) {
        if (wsClients.isEmpty()) return
        val json = mapper.writeValueAsString(mapOf("type" to type, "data" to payload))
        for (client in wsClients) {
            runCatching { client.send(json) }
        }
    }

    private fun buildStatusSnapshot(): Map<String, Any?> = mapOf(
        "version" to BuildInfo.VERSION_STRING,
        "mjpegPort" to mjpegPort,
        "activePipeline" to pipelineManager.currentPipelineName,
        "activePipelineIndex" to pipelineManager.currentPipelineIndex,
        "activeSource" to inputSourceManager.currentInputSource?.name,
        "paused" to pipelineManager.paused,
        "overlay" to overlayEnabled,
        "buildRunning" to pipelineManager.compiledPipelineManager.isBuildRunning,
        "fps" to stats.avgFps,
        "pipelineMs" to stats.avgPipelineTime,
        "overheadMs" to stats.avgOverheadTime
    )

    private fun buildTunablesPayload(): List<Map<String, Any?>> =
        tunerManager.fields.map { field: TunableField<*> ->
            mapOf(
                "name" to field.fieldName,
                "type" to field.fieldTypeName,
                "allowMode" to field.allowMode.name,
                "values" to field.tunableValues.mapIndexed { idx, tv ->
                    mapOf(
                        "index" to idx,
                        "value" to tv.value.toString()
                    )
                }
            )
        }

    override fun close() {
        runCatching { app?.stop() }
        runCatching { ntBridge?.close() }
        runCatching { matPoster?.close() }
    }
}
