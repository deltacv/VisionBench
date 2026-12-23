/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.server

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.serivesmejia.eocvsim.BuildInfo
import com.github.serivesmejia.eocvsim.input.InputSourceManager
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.server.routes.ConfigRoutes
import com.github.serivesmejia.eocvsim.server.routes.PipelineRoutes
import com.github.serivesmejia.eocvsim.server.routes.ServerRoutes
import com.github.serivesmejia.eocvsim.server.routes.SourceRoutes
import com.github.serivesmejia.eocvsim.server.routes.StreamRoutes
import com.github.serivesmejia.eocvsim.server.routes.TunerRoutes
import com.github.serivesmejia.eocvsim.server.routes.WorkspaceRoutes
import com.github.serivesmejia.eocvsim.tuner.TunerManager
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.workspace.WorkspaceManager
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
    private val workspaceManager: WorkspaceManager by inject()
    private val stats: PipelineStatisticsCalculator by inject()
    private val viewport: OpenCvViewport by inject()
    private val onInitFinished: EventHandler by inject(named("onInitFinished"))

    private val mapper = ObjectMapper()
    private val wsClients = CopyOnWriteArrayList<WsContext>()

    private var app: Javalin? = null
    private var matPoster: ServerMatPoster? = null
    private var ntBridge: NetworkTablesBridge? = null

    @Volatile
    var overlayEnabled: Boolean = initialOverlayEnabled
        private set

    private val sourceRoutes = SourceRoutes(mapper)
    private val tunerRoutes = TunerRoutes(mapper)
    private val configRoutes = ConfigRoutes(mapper, ::broadcastEvent)
    private val workspaceRoutes = WorkspaceRoutes(mapper, ::broadcastEvent)
    private val routeGroups: List<ServerRoutes> = listOf(
        PipelineRoutes(mapper, ::buildStatusSnapshot),
        sourceRoutes,
        tunerRoutes,
        configRoutes,
        workspaceRoutes,
        StreamRoutes(
            mapper = mapper,
            getOverlayEnabled = { overlayEnabled },
            applyOverlayMode = ::applyOverlayMode,
            broadcastStatus = { broadcastEvent("status", buildStatusSnapshot()) }
        )
    )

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

        routeGroups.forEach { it.register(javalin) }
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
                            "tunables" to tunerRoutes.buildTunablesPayload(),
                            "workspace" to workspaceRoutes.buildWorkspacePayload()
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
            broadcastEvent("tunablesUpdated", mapOf("fields" to tunerRoutes.buildTunablesPayload()))
        }
        inputSourceManager.onInputSourceAdded {
            broadcastEvent("sourcesUpdated", sourceRoutes.buildSourcesPayload())
        }
        inputSourceManager.onInputSourceRemoved {
            broadcastEvent("sourcesUpdated", sourceRoutes.buildSourcesPayload())
        }
        workspaceManager.onWorkspaceChange {
            broadcastEvent("workspaceUpdated", workspaceRoutes.buildWorkspacePayload())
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

    override fun close() {
        runCatching { app?.stop() }
        runCatching { ntBridge?.close() }
        runCatching { matPoster?.close() }
    }
}
