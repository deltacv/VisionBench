/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.eocvsim.plugin.api

import org.deltacv.eocvsim.plugin.EOCVSimPlugin
import java.nio.ByteBuffer

/**
 * Incoming HTTP request dispatched in-process to a plugin's [PluginHttpHandler].
 */
class PluginHttpRequest(
    val method: String,
    val path: String,
    val queryString: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray = ByteArray(0)
) {
    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
}

/**
 * HTTP response returned in-process by a plugin's [PluginHttpHandler].
 */
class PluginHttpResponse(
    val status: Int = 200,
    val contentType: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray = ByteArray(0)
) {
    companion object {
        fun text(text: String, status: Int = 200, contentType: String = "text/plain; charset=utf-8"): PluginHttpResponse =
            PluginHttpResponse(status = status, contentType = contentType, body = text.toByteArray(Charsets.UTF_8))

        fun json(json: String, status: Int = 200): PluginHttpResponse =
            PluginHttpResponse(status = status, contentType = "application/json; charset=utf-8", body = json.toByteArray(Charsets.UTF_8))

        fun bytes(
            bytes: ByteArray,
            contentType: String = "application/octet-stream",
            status: Int = 200,
            headers: Map<String, String> = emptyMap()
        ): PluginHttpResponse =
            PluginHttpResponse(status = status, contentType = contentType, headers = headers, body = bytes)
    }
}

/**
 * Direct HTTP request callback invoked in-process by the host server under `/plugin/<pluginId>/<id>/`.
 */
fun interface PluginHttpHandler {
    fun handle(request: PluginHttpRequest): PluginHttpResponse
}

/**
 * Active WebSocket client session connected to `/plugin/<pluginId>/<id>/ws`.
 */
interface PluginWsSession {
    val sessionId: String
    fun sendText(text: String)
    fun sendBinary(bytes: ByteBuffer)
    fun sendBinary(bytes: ByteArray)
    fun close(code: Int = 1000, reason: String = "")
}

/**
 * Direct WebSocket lifecycle callbacks invoked in-process by the host server.
 */
interface PluginWsHandler {
    fun onConnect(session: PluginWsSession) {}
    fun onText(session: PluginWsSession, text: String) {}
    fun onBinary(session: PluginWsSession, data: ByteBuffer) {}
    fun onClose(session: PluginWsSession, statusCode: Int, reason: String?) {}
    fun onError(session: PluginWsSession, error: Throwable?) {}
}

/**
 * Describes direct HTTP and/or WebSocket callbacks exposed by a plugin through
 * the host web server under `/plugin/<pluginId>/<id>/` without allocating any extra ports.
 */
data class PluginProxyTarget(
    val id: String,
    val httpHandler: PluginHttpHandler? = null,
    val wsHandler: PluginWsHandler? = null
) {
    init {
        require(id.isNotBlank() && id.all { it.isLetterOrDigit() || it == '-' || it == '_' }) {
            "PluginProxyTarget id must be non-blank and contain only [A-Za-z0-9_-]"
        }
        require(httpHandler != null || wsHandler != null) {
            "PluginProxyTarget must provide at least one of httpHandler or wsHandler"
        }
    }
}

/**
 * Active web endpoint handle. Closing it unregisters `/plugin/<pluginId>/<id>/` routes
 * and closes any active WebSocket sessions.
 */
interface PluginProxyHandle : AutoCloseable {
    val basePath: String
    val wsPath: String?
    override fun close()
}

/**
 * Allows plugins running under VisionBenchServer to expose browser UIs or APIs through
 * the server's single HTTP/WS port (`/plugin/<pluginId>/<id>/`) via direct in-process callbacks.
 */
abstract class WebProxyApi(owner: EOCVSimPlugin) : Api(owner) {
    /**
     * Whether dynamic plugin HTTP/WS hosting is supported in the current runtime.
     */
    abstract val isSupported: Boolean

    /**
     * Registers direct HTTP/WS callbacks and returns a handle with the public [PluginProxyHandle.basePath].
     */
    abstract fun registerProxy(target: PluginProxyTarget): PluginProxyHandle
}
