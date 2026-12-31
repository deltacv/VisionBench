/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.server

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.serivesmejia.eocvsim.BuildInfo
import com.github.serivesmejia.eocvsim.input.InputSourceManager
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.recovery.RecoveryManager
import com.github.serivesmejia.eocvsim.server.routes.ConfigRoutes
import com.github.serivesmejia.eocvsim.server.routes.EditorRoutes
import com.github.serivesmejia.eocvsim.server.routes.PipelineRoutes
import com.github.serivesmejia.eocvsim.server.routes.PluginProxyRoutes
import com.github.serivesmejia.eocvsim.server.routes.ServerRoutes
import com.github.serivesmejia.eocvsim.server.routes.SourceRoutes
import com.github.serivesmejia.eocvsim.server.routes.StreamRoutes
import com.github.serivesmejia.eocvsim.server.routes.TunerRoutes
import com.github.serivesmejia.eocvsim.server.routes.WorkspaceRoutes
import com.github.serivesmejia.eocvsim.tuner.TunerManager
import com.github.serivesmejia.eocvsim.util.NotificationManager
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.util.ports.WebProxyRegistry
import com.github.serivesmejia.eocvsim.workspace.WorkspaceManager
import io.javalin.Javalin
import io.javalin.json.JavalinJackson
import io.javalin.websocket.WsContext
import org.deltacv.common.pipeline.PipelineStatisticsCalculator
import org.deltacv.common.util.loggerForThis
import org.deltacv.eocvsim.plugin.api.PluginProxyHandle
import org.deltacv.eocvsim.plugin.api.PluginProxyTarget
import org.deltacv.eocvsim.plugin.loader.PluginManager
import org.deltacv.vision.external.OffscreenSkiaOpenCvViewport
import org.deltacv.vision.external.PipelineRenderHook
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import org.openftc.easyopencv.OpenCvViewport
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Embedded Javalin HTTP REST + WebSocket server for headless VisionBench pipeline processing.
 */
class VisionBenchServer(
    private val httpPort: Int = 5800,
    private val mjpegPort: Int = 1181,
    private val ntTeam: Int? = null,
    private val ntServer: String? = null,
    initialOverlayEnabled: Boolean = true,
    private val remoteOnlySuperAccess: Boolean = false
) : KoinComponent, AutoCloseable, WebProxyRegistry {

    private val logger by loggerForThis()

    private val pipelineManager: PipelineManager by inject()
    private val inputSourceManager: InputSourceManager by inject()
    private val tunerManager: TunerManager by inject()
    private val workspaceManager: WorkspaceManager by inject()
    private val recoveryManager: RecoveryManager by inject()
    private val notificationManager: NotificationManager by inject()
    private val pluginManager: PluginManager by inject()
    private val stats: PipelineStatisticsCalculator by inject()
    private val viewport: OpenCvViewport by inject()
    private val onInitFinished: EventHandler by inject(named("onInitFinished"))

    private val mapper = ObjectMapper()
    private val wsClients = CopyOnWriteArrayList<WsContext>()
    private val proxyHttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(3))
        .build()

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
    private val editorRoutes = EditorRoutes(mapper)
    private val pluginProxyRoutes = PluginProxyRoutes()
    private val routeGroups: List<ServerRoutes> = listOf(
        PipelineRoutes(mapper, ::buildStatusSnapshot),
        sourceRoutes,
        tunerRoutes,
        configRoutes,
        workspaceRoutes,
        editorRoutes,
        pluginProxyRoutes,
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
            if (javaClass.getResource("/web") != null) {
                config.staticFiles.add("/web")
            }
        }

        javalin.exception(com.fasterxml.jackson.core.JsonProcessingException::class.java) { e, ctx ->
            ctx.status(400).json(mapOf("error" to "Invalid JSON body: ${e.originalMessage}"))
        }

        routeGroups.forEach { it.register(javalin) }
        registerSuperAccessProxyRoutes(javalin)
        registerWebSocket(javalin)
        subscribeEngineEvents()

        pluginManager.setSuperAccessActivityListener {
            broadcastEvent("superAccessCheckPending", emptyMap<String, Any>())
        }

        workspaceManager.setFileEditorDirtyListener { path, dirty ->
            broadcastEvent("fileEditorDirty", mapOf("path" to path, "dirty" to dirty))
        }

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
            logger.info("VisionBenchServer engine ready (MJPEG on port {}, overlay={})", mjpegPort, overlayEnabled)
        }

        app = javalin
        javalin.start(httpPort)
        logger.info("VisionBenchServer HTTP/WS listening on port {}", httpPort)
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
                runCatching {
                    ctx.send(
                        mapper.writeValueAsString(
                            mapOf(
                                "type" to "snapshot",
                                "status" to buildStatusSnapshot(),
                                "tunables" to tunerRoutes.buildTunablesPayload(),
                                "workspace" to workspaceRoutes.buildWorkspacePayload(),
                                "superAccessPending" to pluginManager.hasPendingSuperAccessRequest
                            )
                        )
                    )
                }.onFailure {
                    wsClients.remove(ctx)
                }
            }
            ws.onClose { ctx ->
                wsClients.remove(ctx)
            }
            ws.onError { ctx ->
                wsClients.remove(ctx)
            }
        }
    }

    @Volatile
    private var lastStatsBroadcastMs = 0L

    private fun subscribeEngineEvents() {
        pipelineManager.onPipelineChange {
            broadcastEvent("pipelineChange", mapOf(
                "index" to pipelineManager.currentPipelineIndex,
                "name" to pipelineManager.currentPipelineName
            ))
        }
        pipelineManager.onPipelineControlChange {
            broadcastEvent("pipelineControlChange", mapOf(
                "control" to serializePipelineControl(pipelineManager.activeControlInfo)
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
        workspaceManager.onRecoveryChange {
            broadcastEvent("workspaceUpdated", workspaceRoutes.buildWorkspacePayload())
        }
        recoveryManager.onPendingChanged {
            broadcastEvent("workspaceUpdated", workspaceRoutes.buildWorkspacePayload())
        }
        notificationManager.onNotification.attachPayload { event ->
            broadcastEvent(
                "notification",
                mapOf(
                    "kind" to event.kind.name.lowercase(),
                    "title" to event.title,
                    "message" to event.message,
                    "level" to event.level.name.lowercase(),
                    "icon" to event.iconId,
                    "owner" to event.ownerNamespace
                )
            )
        }
    }

    private fun broadcastEvent(type: String, payload: Any) {
        if (wsClients.isEmpty()) return
        val json = mapper.writeValueAsString(mapOf("type" to type, "data" to payload))
        for (client in wsClients) {
            runCatching { client.send(json) }.onFailure {
                wsClients.remove(client)
            }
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
        "overheadMs" to stats.avgOverheadTime,
        "pipelineControl" to serializePipelineControl(pipelineManager.activeControlInfo)
    )

    private fun serializePipelineControl(
        info: org.deltacv.eocvsim.plugin.api.PipelineManagerApi.PipelineControlInfo?
    ): Map<String, Any?>? = info?.let {
        mapOf(
            "ownerNamespace" to it.ownerNamespace,
            "ownerLabel" to it.ownerLabel,
            "reason" to it.reason,
            "ttlMs" to it.ttlMs,
            "expiresAtMs" to it.expiresAtMs,
            "canRelease" to it.canRelease
        )
    }

    private fun isLocalInterfaceAddress(addr: InetAddress): Boolean {
        if (addr.isLoopbackAddress) return true
        return runCatching {
            NetworkInterface.getNetworkInterfaces()?.asSequence()
                ?.flatMap { it.inetAddresses.asSequence() }
                ?.any { it == addr } ?: false
        }.getOrDefault(false)
    }

    private fun isSuperAccessClientAllowed(ctx: io.javalin.http.Context): Boolean {
        if (remoteOnlySuperAccess) {
            val isLocal = runCatching { isLocalInterfaceAddress(InetAddress.getByName(ctx.ip())) }.getOrDefault(true)
            if (isLocal) return false
        }
        val secFetchSite = ctx.header("Sec-Fetch-Site")?.trim()
        if (secFetchSite.equals("cross-site", ignoreCase = true)) {
            return false
        }
        val origin = ctx.header("Origin")?.trim()
        if (!origin.isNullOrEmpty()) {
            val originHost = runCatching { URI.create(origin).host?.removeSurrounding("[", "]") }.getOrNull()
            val rawHost = ctx.host()?.trim()
            val reqHost = rawHost?.let {
                runCatching { URI.create("http://$it").host?.removeSurrounding("[", "]") }.getOrNull()
            }
            if (originHost == null || reqHost == null || !originHost.equals(reqHost, ignoreCase = true)) {
                return false
            }
        }
        return true
    }

    private fun registerSuperAccessProxyRoutes(javalin: Javalin) {
        javalin.get("/api/superaccess/pending") { ctx ->
            if (!isSuperAccessClientAllowed(ctx)) {
                ctx.status(403).json(mapOf("error" to "SuperAccess access denied for this origin/client"))
                return@get
            }
            val port = pluginManager.superAccessDaemonHttpPort
            if (port == null) {
                ctx.contentType("application/json").result("[]")
                return@get
            }
            val reqBuilder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/pending"))
                .timeout(Duration.ofSeconds(5))
                .GET()
            pluginManager.superAccessDaemonHttpToken?.let { token ->
                reqBuilder.header("Authorization", "Bearer $token")
            }
            val resp = runCatching { proxyHttpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString()) }.getOrNull()
            if (resp == null) {
                ctx.contentType("application/json").result("[]")
            } else {
                ctx.status(resp.statusCode()).contentType("application/json").result(resp.body())
            }
        }

        javalin.post("/api/superaccess/respond") { ctx ->
            if (!isSuperAccessClientAllowed(ctx)) {
                ctx.status(403).json(mapOf("error" to "SuperAccess access denied for this origin/client"))
                return@post
            }
            val port = pluginManager.superAccessDaemonHttpPort
            if (port == null) {
                ctx.status(503).json(mapOf("error" to "SuperAccessDaemon HTTP endpoint is not active"))
                return@post
            }
            val reqBuilder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/respond"))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(ctx.body()))
            pluginManager.superAccessDaemonHttpToken?.let { token ->
                reqBuilder.header("Authorization", "Bearer $token")
            }
            val resp = runCatching { proxyHttpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString()) }.getOrNull()
            if (resp == null) {
                ctx.status(502).json(mapOf("error" to "Failed to reach SuperAccessDaemon"))
            } else {
                if (resp.statusCode() in 200..299) {
                    broadcastEvent("superAccessCheckPending", emptyMap<String, Any>())
                }
                ctx.status(resp.statusCode()).contentType("application/json").result(resp.body())
            }
        }
    }

    override fun register(pluginId: String, target: PluginProxyTarget): PluginProxyHandle =
        pluginProxyRoutes.registerTarget(pluginId, target)

    override fun unregisterAll(pluginId: String) {
        pluginProxyRoutes.unregisterAll(pluginId)
    }

    override fun close() {
        pluginManager.setSuperAccessActivityListener(null)
        workspaceManager.setFileEditorDirtyListener(null)
        runCatching { app?.stop() }
        runCatching { ntBridge?.close() }
        runCatching { matPoster?.close() }
    }
}
