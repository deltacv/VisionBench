/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.server.routes

import io.javalin.Javalin
import io.javalin.http.Context
import io.javalin.http.HandlerType
import io.javalin.websocket.WsContext
import org.deltacv.common.util.loggerForThis
import org.deltacv.eocvsim.plugin.api.PluginHttpRequest
import org.deltacv.eocvsim.plugin.api.PluginProxyHandle
import org.deltacv.eocvsim.plugin.api.PluginProxyTarget
import org.deltacv.eocvsim.plugin.api.PluginWsSession
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

class PluginProxyRoutes : ServerRoutes {

    private val logger by loggerForThis()

    private data class RegisteredProxy(
        val pluginId: String,
        val target: PluginProxyTarget
    )

    private data class ActiveWsSession(
        val proxyKey: String,
        val wsCtx: WsContext,
        val session: PluginWsSession
    )

    private val proxies = ConcurrentHashMap<String, RegisteredProxy>()
    private val activeWsSessions = ConcurrentHashMap<String, ActiveWsSession>()

    fun registerTarget(pluginId: String, target: PluginProxyTarget): PluginProxyHandle {
        val key = "$pluginId/${target.id}"
        proxies[key] = RegisteredProxy(pluginId, target)
        val basePath = "/plugin/$pluginId/${target.id}/"
        val wsPath = if (target.wsHandler != null) "${basePath}ws" else null
        logger.info("Registered plugin web endpoint {} (http={}, ws={})", basePath, target.httpHandler != null, wsPath != null)
        return object : PluginProxyHandle {
            override val basePath: String = basePath
            override val wsPath: String? = wsPath
            override fun close() {
                proxies.remove(key)
                closeSessionsForKey(key)
                logger.info("Unregistered plugin web endpoint {}", basePath)
            }
        }
    }

    fun unregisterAll(pluginId: String) {
        val prefix = "$pluginId/"
        val removedKeys = proxies.keys.filter { it.startsWith(prefix) }
        removedKeys.forEach { key ->
            proxies.remove(key)
            closeSessionsForKey(key)
        }
    }

    private fun closeSessionsForKey(key: String) {
        activeWsSessions.values
            .filter { it.proxyKey == key }
            .forEach {
                activeWsSessions.remove(it.wsCtx.sessionId())
                runCatching { it.wsCtx.closeSession(1001, "Plugin endpoint closed") }
            }
    }

    override fun register(javalin: Javalin) {
        javalin.get("/plugin/{plugin}/{id}") { ctx ->
            if (!ctx.path().endsWith("/")) {
                val encPlugin = java.net.URLEncoder.encode(ctx.pathParam("plugin"), java.nio.charset.StandardCharsets.UTF_8)
                val encId = java.net.URLEncoder.encode(ctx.pathParam("id"), java.nio.charset.StandardCharsets.UTF_8)
                ctx.redirect("/plugin/$encPlugin/$encId/")
            } else {
                handleHttpCallback(ctx, explicitSubpath = "")
            }
        }

        javalin.ws("/plugin/{plugin}/{id}/ws") { ws ->
            ws.onConnect { ctx ->
                val key = "${ctx.pathParam("plugin")}/${ctx.pathParam("id")}"
                val handler = proxies[key]?.target?.wsHandler
                if (handler == null) {
                    ctx.closeSession(1008, "Plugin WebSocket endpoint not found")
                    return@onConnect
                }

                val session = JavalinPluginWsSession(ctx)
                activeWsSessions[ctx.sessionId()] = ActiveWsSession(key, ctx, session)
                runCatching { handler.onConnect(session) }
                    .onFailure {
                        activeWsSessions.remove(ctx.sessionId())
                        logger.warn("Plugin WS onConnect failed for $key", it)
                        runCatching { ctx.closeSession(1011, "Plugin WS onConnect failed") }
                    }
            }

            ws.onMessage { ctx ->
                val key = "${ctx.pathParam("plugin")}/${ctx.pathParam("id")}"
                val handler = proxies[key]?.target?.wsHandler ?: return@onMessage
                val session = activeWsSessions[ctx.sessionId()]?.session ?: return@onMessage
                runCatching { handler.onText(session, ctx.message()) }
                    .onFailure { logger.warn("Plugin WS onText failed for $key", it) }
            }

            ws.onBinaryMessage { ctx ->
                val key = "${ctx.pathParam("plugin")}/${ctx.pathParam("id")}"
                val handler = proxies[key]?.target?.wsHandler ?: return@onBinaryMessage
                val session = activeWsSessions[ctx.sessionId()]?.session ?: return@onBinaryMessage
                val buffer = ByteBuffer.wrap(ctx.data(), ctx.offset(), ctx.length()).asReadOnlyBuffer()
                runCatching { handler.onBinary(session, buffer) }
                    .onFailure { logger.warn("Plugin WS onBinary failed for $key", it) }
            }

            ws.onClose { ctx ->
                val key = "${ctx.pathParam("plugin")}/${ctx.pathParam("id")}"
                val active = activeWsSessions.remove(ctx.sessionId()) ?: return@onClose
                val handler = proxies[key]?.target?.wsHandler ?: return@onClose
                runCatching { handler.onClose(active.session, ctx.status(), ctx.reason()) }
                    .onFailure { logger.warn("Plugin WS onClose failed for $key", it) }
            }

            ws.onError { ctx ->
                val key = "${ctx.pathParam("plugin")}/${ctx.pathParam("id")}"
                val active = activeWsSessions[ctx.sessionId()] ?: return@onError
                val handler = proxies[key]?.target?.wsHandler ?: return@onError
                runCatching { handler.onError(active.session, ctx.error()) }
                    .onFailure { logger.warn("Plugin WS onError failed for $key", it) }
            }
        }

        val methods = listOf(
            HandlerType.GET,
            HandlerType.POST,
            HandlerType.PUT,
            HandlerType.DELETE,
            HandlerType.PATCH,
            HandlerType.HEAD,
            HandlerType.OPTIONS
        )
        for (method in methods) {
            javalin.addHttpHandler(method, "/plugin/{plugin}/{id}/<subpath>") { ctx ->
                handleHttpCallback(ctx)
            }
        }
    }

    private fun handleHttpCallback(ctx: Context, explicitSubpath: String? = null) {
        val key = "${ctx.pathParam("plugin")}/${ctx.pathParam("id")}"
        val handler = proxies[key]?.target?.httpHandler
        if (handler == null) {
            ctx.status(404).result("Plugin HTTP endpoint not found")
            return
        }

        val rawSubpath = (explicitSubpath ?: ctx.pathParam("subpath")).trimStart('/')
        val path = "/$rawSubpath"
        val bodyBytes = when (ctx.method().name) {
            "POST", "PUT", "PATCH" -> ctx.bodyAsBytes()
            else -> ByteArray(0)
        }

        val req = PluginHttpRequest(
            method = ctx.method().name,
            path = path,
            queryString = ctx.queryString(),
            headers = ctx.headerMap(),
            body = bodyBytes
        )

        val resp = runCatching { handler.handle(req) }
            .onFailure { logger.warn("Plugin HTTP handler failed for $key $path", it) }
            .getOrNull()

        if (resp == null) {
            ctx.status(500).result("Plugin HTTP handler error")
            return
        }

        resp.contentType?.let { ctx.contentType(it) }
        resp.headers.forEach { (k, v) -> ctx.header(k, v) }
        ctx.status(resp.status).result(resp.body)
    }

    private class JavalinPluginWsSession(
        private val ctx: WsContext
    ) : PluginWsSession {
        override val sessionId: String = ctx.sessionId()

        override fun sendText(text: String) {
            runCatching { ctx.send(text) }
        }

        override fun sendBinary(bytes: ByteBuffer) {
            runCatching { ctx.send(bytes) }
        }

        override fun sendBinary(bytes: ByteArray) {
            runCatching { ctx.send(ByteBuffer.wrap(bytes)) }
        }

        override fun close(code: Int, reason: String) {
            runCatching { ctx.closeSession(code, reason) }
        }
    }
}
