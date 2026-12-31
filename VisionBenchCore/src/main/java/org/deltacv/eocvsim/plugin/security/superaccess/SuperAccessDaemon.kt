/*
 * Copyright (c) 2024 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.eocvsim.plugin.security.superaccess

import com.github.serivesmejia.eocvsim.util.extension.fileHash
import com.github.serivesmejia.eocvsim.util.extension.plus
import com.github.serivesmejia.eocvsim.util.serialization.JacksonJsonSupport
import org.deltacv.common.util.loggerForThis
import com.fasterxml.jackson.annotation.JsonTypeInfo
import com.github.serivesmejia.eocvsim.util.ports.SuperAccessInteractivePrompter
import com.github.serivesmejia.eocvsim.util.ports.SuperAccessPrompter
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.deltacv.common.util.serialization.Toml
import org.deltacv.eocvsim.plugin.loader.PluginInfo
import org.deltacv.eocvsim.plugin.loader.PluginManager
import org.deltacv.eocvsim.plugin.loader.PluginManager.Companion.GENERIC_LAWYER_YEET
import org.deltacv.eocvsim.plugin.loader.PluginManager.Companion.GENERIC_SUPERACCESS_WARN
import org.deltacv.eocvsim.plugin.security.Authority
import org.deltacv.eocvsim.plugin.security.AuthorityFetcher
import org.deltacv.eocvsim.plugin.security.MutablePluginSignature
import org.java_websocket.client.WebSocketClient
import org.java_websocket.handshake.ServerHandshake
import java.awt.GraphicsEnvironment
import java.io.File
import java.lang.Exception
import java.net.InetSocketAddress
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.ZipFile
import kotlin.concurrent.withLock
import kotlin.system.exitProcess

object SuperAccessDaemon {
    val logger by loggerForThis()

    val mapper = JacksonJsonSupport.ipcMapper

    private val uniqueId = AtomicInteger(0)

    @JsonTypeInfo(use = JsonTypeInfo.Id.CLASS, include = JsonTypeInfo.As.PROPERTY, property = "@class")
    sealed class SuperAccessMessage {
        data class Request(var pluginPath: String, var signature: MutablePluginSignature, var reason: String) : SuperAccessMessage()
        data class Check(var pluginPath: String) : SuperAccessMessage()

        var id = uniqueId.getAndIncrement()
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.CLASS, include = JsonTypeInfo.As.PROPERTY, property = "@class")
    sealed class SuperAccessResponse(val id: Int    ) {
        class Success(id: Int) : SuperAccessResponse(id)
        class Failure(id: Int) : SuperAccessResponse(id)
        class HttpServerReady(val httpPort: Int) : SuperAccessResponse(-1)
    }

    private data class PendingHttpPrompt(
        val id: Int,
        val pluginName: String,
        val reason: String,
        val untrusted: Boolean,
        val authorityName: String?,
        val callback: (Boolean) -> Unit
    )

    val SUPERACCESS_FILE = PluginManager.PLUGIN_CACHING_FOLDER + File.separator + "superaccess.txt"

    private val access = ConcurrentHashMap<String, Boolean>()
    private val fileLock = ReentrantLock()

    @JvmStatic
    fun main(args: Array<String>) {
        if(args.size < 2) {
            logger.error("Usage: <port> <autoAcceptOnTrusted (true/false)> [prompterArgs...]")
            exitProcess(-1)
        }

        val isHeadless = GraphicsEnvironment.isHeadless()
        val prompter = SuperAccessPrompter.fromDaemonArgs(args.drop(2))
        val httpToken = args.drop(2 + prompter.toDaemonArgs().size).firstOrNull()?.takeIf { it.isNotBlank() }

        if (!isHeadless) {
            System.setProperty("sun.java2d.d3d", "false")
            System.setProperty("apple.awt.UIElement", "true")
            System.setProperty("apple.awt.application.appearance", "system")
            System.setProperty("apple.awt.application.name", "VisionBench - SuperAccess")
        }

        // start websocket client, listen for EOCV-Sim's requests
        WsClient(
            args[0].toIntOrNull() ?: throw IllegalArgumentException("Port is not a valid int"),
            args[1].toBoolean(),
            prompter,
            httpToken
        ).connect()
    }

    class WsClient(
        port: Int,
        val autoacceptTrusted: Boolean,
        val prompter: SuperAccessPrompter = SuperAccessPrompter.None,
        val httpToken: String? = null
    ) : WebSocketClient(URI("ws://localhost:$port")) {

        private val executor = Executors.newFixedThreadPool(4)
        private val pendingHttpPrompts = ConcurrentHashMap<Int, PendingHttpPrompt>()
        private val swingPrompter: SuperAccessInteractivePrompter? = (prompter as? SuperAccessPrompter.Interactive)?.let { interactive ->
            runCatching {
                Class.forName(interactive.className).getDeclaredConstructor().newInstance() as SuperAccessInteractivePrompter
            }.onFailure {
                logger.error("Failed to instantiate prompter class '${interactive.className}'", it)
            }.getOrNull()
        }

        private var httpServer: HttpServer? = null
        private var boundHttpPort: Int? = null

        init {
            if (prompter is SuperAccessPrompter.Http) {
                startIsolatedHttpPromptServer()
            }
        }

        private fun startIsolatedHttpPromptServer() {
            val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            srv.executor = Executors.newFixedThreadPool(2)
            boundHttpPort = srv.address.port

            srv.createContext("/pending") { exchange ->
                addCors(exchange)
                if (exchange.requestMethod.equals("OPTIONS", ignoreCase = true)) {
                    exchange.sendResponseHeaders(204, -1)
                    exchange.close()
                    return@createContext
                }
                if (!isAuthorized(exchange)) {
                    sendJson(exchange, 401, """{"error":"Unauthorized"}""")
                    return@createContext
                }
                val list = pendingHttpPrompts.values.map {
                    mapOf(
                        "id" to it.id,
                        "pluginName" to it.pluginName,
                        "reason" to it.reason,
                        "untrusted" to it.untrusted,
                        "authorityName" to it.authorityName
                    )
                }
                sendJson(exchange, 200, mapper.writeValueAsString(list))
            }

            srv.createContext("/respond") { exchange ->
                addCors(exchange)
                if (exchange.requestMethod.equals("OPTIONS", ignoreCase = true)) {
                    exchange.sendResponseHeaders(204, -1)
                    exchange.close()
                    return@createContext
                }
                if (!isAuthorized(exchange)) {
                    sendJson(exchange, 401, """{"error":"Unauthorized"}""")
                    return@createContext
                }
                if (!exchange.requestMethod.equals("POST", ignoreCase = true)) {
                    sendJson(exchange, 405, """{"error":"Method not allowed"}""")
                    return@createContext
                }

                val bodyBytes = exchange.requestBody.readAllBytes()
                val tree = runCatching { mapper.readTree(bodyBytes) }.getOrNull()
                val id = tree?.get("id")?.asInt()
                val granted = tree?.get("granted")?.asBoolean()
                if (id == null || granted == null) {
                    sendJson(exchange, 400, """{"error":"Missing 'id' or 'granted'"}""")
                    return@createContext
                }

                val pending = pendingHttpPrompts.remove(id)
                if (pending == null) {
                    sendJson(exchange, 404, """{"error":"Prompt not found"}""")
                    return@createContext
                }

                pending.callback(granted)
                sendJson(exchange, 200, mapper.writeValueAsString(mapOf("ok" to true, "id" to id, "granted" to granted)))
            }

            srv.start()
            httpServer = srv
            logger.info("SuperAccessDaemon isolated HTTP prompt server listening on 127.0.0.1:${srv.address.port}")
        }

        private fun isAuthorized(exchange: HttpExchange): Boolean {
            val expected = httpToken ?: return true
            val authHeader = exchange.requestHeaders.getFirst("Authorization") ?: return false
            if (!authHeader.startsWith("Bearer ")) return false
            val provided = authHeader.removePrefix("Bearer ").trim()
            return java.security.MessageDigest.isEqual(
                expected.toByteArray(StandardCharsets.UTF_8),
                provided.toByteArray(StandardCharsets.UTF_8)
            )
        }

        private fun addCors(exchange: HttpExchange) {
            exchange.responseHeaders.set("Access-Control-Allow-Origin", "*")
            exchange.responseHeaders.set("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
            exchange.responseHeaders.set("Access-Control-Allow-Headers", "Content-Type, Authorization")
        }

        private fun sendJson(exchange: HttpExchange, status: Int, json: String) {
            val bytes = json.toByteArray(StandardCharsets.UTF_8)
            exchange.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }

        override fun onOpen(p0: ServerHandshake?) {
            logger.info("SuperAccessDaemon connection opened.")
            logger.info("Autoaccept on trusted: $autoacceptTrusted")
            boundHttpPort?.let { port ->
                send(mapper.writeValueAsString(SuperAccessResponse.HttpServerReady(port)))
            }
        }

        override fun onMessage(msg: String) {
            val message = mapper.readValue(msg, SuperAccessMessage::class.java)

            executor.submit {
                when (message) {
                    is SuperAccessMessage.Request -> {
                        handleRequest(message)
                    }

                    is SuperAccessMessage.Check -> {
                        handleCheck(message)
                    }
                }
            }
        }

        private fun handleRequest(message: SuperAccessMessage.Request) {
            val pluginFile = File(message.pluginPath)

            val parser = parsePlugin(pluginFile) ?: run {
                logger.error("Failed to parse plugin at ${message.pluginPath}")
                send(mapper.writeValueAsString(SuperAccessResponse.Failure(message.id)))
                return@handleRequest
            }

            val hasAccess = fileLock.withLock {
                SUPERACCESS_FILE.exists() && SUPERACCESS_FILE.readLines().contains(pluginFile.fileHash())
            }

            if(hasAccess) {
                accessGranted(message.id, message.pluginPath)
                return
            }

            logger.info("Requesting SuperAccess for ${message.pluginPath}")

            var validAuthority: Authority? = null
            var untrusted = false

            if(message.signature.authority != null) {
                val declaredAuthority = message.signature.authority!!
                val authorityName = declaredAuthority.name

                val fetchedAuthorityKey = AuthorityFetcher.fetchAuthority(authorityName)?.publicKey

                if(fetchedAuthorityKey == null) {
                    logger.error("Failed to fetch authority $authorityName")
                } else {
                    if(fetchedAuthorityKey.encoded.contentEquals(declaredAuthority.publicKey)) {
                        logger.info("Authority key matches the fetched key for $authorityName")
                        validAuthority = Authority(authorityName, fetchedAuthorityKey)
                    } else {
                        logger.warn("Authority key does not match the fetched key for $authorityName")
                        untrusted = true
                    }
                }
            } else {
                val fetch = AuthorityFetcher.fetchAuthority(parser.author)
                untrusted = fetch != null // the plugin is claiming to be made by the authority, but it's not signed by them
            }

            val reason = message.reason

            val name = parser.nameWithVersionAndAuthor

            var warning = "<html>$GENERIC_SUPERACCESS_WARN"
            if(reason.trim().isNotBlank()) {
                warning += "<br><br><i>$reason</i>"
            }

            // helper function to grant access, avoid code duplication
            fun grant() {
                fileLock.withLock {
                    if (!SUPERACCESS_FILE.exists()) {
                        SUPERACCESS_FILE.createNewFile()
                    }
                    // Re-check in case another thread granted access in the meantime
                    if (!SUPERACCESS_FILE.readLines().contains(pluginFile.fileHash())) {
                        SUPERACCESS_FILE.appendText(pluginFile.fileHash() + "\n")
                    }
                }
                accessGranted(message.id, message.pluginPath)
            }

            warning += if(validAuthority != null) {
                "<br><br>This plugin has been digitally signed by <b>${validAuthority.name}</b>.<br>It is a trusted authority in the VisionBench ecosystem."
            } else if(untrusted) {
                "<br><br>This plugin claims to be made by <b>${parser.author}</b>, but it has not been digitally signed by them.<br><h2>Beware of potential security risks.</h2>"
            } else {
                GENERIC_LAWYER_YEET
            }

            warning += "</html>"

            if(validAuthority != null && autoacceptTrusted) {
                grant()
                logger.info("Granted automatic SuperAccess to $name. The plugin has been signed by ${validAuthority.name}")
                return
            }

            when {
                swingPrompter != null -> {
                    swingPrompter.prompt(name, warning, validAuthority == null) { granted ->
                        if (granted) grant() else accessDenied(message.id, message.pluginPath)
                    }
                }
                prompter is SuperAccessPrompter.Http -> {
                    logger.info("Awaiting SuperAccess decision for $name on isolated daemon HTTP port $boundHttpPort")
                    pendingHttpPrompts[message.id] = PendingHttpPrompt(
                        id = message.id,
                        pluginName = name,
                        reason = reason,
                        untrusted = validAuthority == null,
                        authorityName = validAuthority?.name,
                        callback = { granted ->
                            if (granted) grant() else accessDenied(message.id, message.pluginPath)
                        }
                    )
                }
                else -> {
                    logger.warn("No SuperAccess prompter configured ($prompter); denying SuperAccess to $name")
                    accessDenied(message.id, message.pluginPath)
                }
            }
        }

        private fun handleCheck(message: SuperAccessMessage.Check) {
            if(access.containsKey(message.pluginPath)) {
                if(access[message.pluginPath] == true) {
                    accessGranted(message.id, message.pluginPath)
                    return
                } else {
                    accessDenied(message.id, message.pluginPath)
                    return
                }
            }

            val pluginFile = File(message.pluginPath)

            val hasAccess = fileLock.withLock {
                SUPERACCESS_FILE.exists() && SUPERACCESS_FILE.readLines().contains(pluginFile.fileHash())
            }

            if(hasAccess) {
                accessGranted(message.id, message.pluginPath)
            } else {
                accessDenied(message.id, message.pluginPath)
            }
        }

        private fun accessGranted(id: Int, pluginPath: String) {
            access[pluginPath] = true
            send(mapper.writeValueAsString(SuperAccessResponse.Success(id)))
        }

        private fun accessDenied(id: Int, pluginPath: String) {
            access[pluginPath] = false
            send(mapper.writeValueAsString(SuperAccessResponse.Failure(id)))
        }

        override fun onClose(p0: Int, p1: String?, p2: Boolean) {
            logger.info("SuperAccessDaemon connection closed: $p0, $p1, $p2")
            exitProcess(-1)
        }

        override fun onError(p0: Exception?) {
            logger.error("Error in SuperAccessDaemon", p0)
        }
    }

    private fun parsePlugin(file: File): PluginInfo? {
        ZipFile(file).use {
            val pluginToml = it.getEntry("plugin.toml")
            if(pluginToml != null) {
                return PluginInfo.fromToml(Toml().read(it.getInputStream(pluginToml)))
            }
        }

        return null
    }
}
