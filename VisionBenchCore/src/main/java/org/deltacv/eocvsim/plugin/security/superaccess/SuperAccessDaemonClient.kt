/*
 * Copyright (c) 2024 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.eocvsim.plugin.security.superaccess

import com.github.serivesmejia.eocvsim.util.JavaProcess
import com.github.serivesmejia.eocvsim.util.ports.SuperAccessPrompter
import com.github.serivesmejia.eocvsim.util.serialization.JacksonJsonSupport
import org.deltacv.common.util.loggerForThis
import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import java.io.File
import java.lang.Exception
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.Condition
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex

typealias ResponseReceiver = (SuperAccessDaemon.SuperAccessResponse) -> Unit
typealias ResponseCondition = (SuperAccessDaemon.SuperAccessResponse) -> Boolean

private data class AccessCache(
    val file: String,
    val hasAccess: Boolean,
    val timestamp: Long
)

class SuperAccessDaemonClient(
    val cacheTTLMillis: Long = 3_000,
    val autoacceptOnTrusted: Boolean,
    val prompter: SuperAccessPrompter = SuperAccessPrompter.None
) {

    val logger by loggerForThis()

    private val startLock = ReentrantLock()
    val startCondition = startLock.newCondition()
    private val initMutex = Mutex()

    private val cacheLock = Any()
    private val accessCache = mutableMapOf<String, AccessCache>()

    // create a new WebSocket server
    private var server: WsServer? = null

    private val activeRequestCount = java.util.concurrent.atomic.AtomicInteger(0)
    val hasActiveRequest: Boolean get() = activeRequestCount.get() > 0

    @Volatile
    var daemonHttpPort: Int? = null
        private set

    val daemonHttpToken: String? = if (prompter is SuperAccessPrompter.Http) {
        ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
            .let { java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
    } else null

    @Volatile
    var onRequestActivity: (() -> Unit)? = null

    private var isInitialized = false
    @Volatile
    private var startupFailed = false

    fun initIfNeeded() {
        if (isInitialized) return

        runBlocking {
            initMutex.lock()
            try {
                if (isInitialized) return@runBlocking
                startupFailed = false

                server = WsServer(
                    startLock,
                    startCondition,
                    autoacceptOnTrusted,
                    prompter,
                    daemonHttpToken,
                    onStartupFailed = { startupFailed = true },
                    onHttpServerReady = { port -> daemonHttpPort = port }
                )
                server!!.start()

                val ready = startLock.withLock {
                    startCondition.await(15, TimeUnit.SECONDS)
                }

                if (!ready || startupFailed) {
                    throw IllegalStateException("SuperAccessDaemonClient failed to initialize within timeout")
                }

                logger.info("SuperAccessDaemonClient initialized")
                isInitialized = true
            } finally {
                initMutex.unlock()
            }
        }
    }

    fun close() {
        runCatching { server?.shutdown() }
        server = null
        isInitialized = false
        daemonHttpPort = null
    }

    fun sendRequest(request: SuperAccessDaemon.SuperAccessMessage.Request, onResponse: (Boolean) -> Unit) {
        initIfNeeded()
        
        if(server!!.connections.isEmpty()) {
            onResponse(false)
            return
        }

        activeRequestCount.incrementAndGet()
        server!!.addResponseReceiver(request.id) { response ->
            activeRequestCount.decrementAndGet()
            val result = when (response) {
                is SuperAccessDaemon.SuperAccessResponse.Success -> {
                    onResponse(true)
                    true
                }

                is SuperAccessDaemon.SuperAccessResponse.Failure -> {
                    onResponse(false)
                    false
                }

                is SuperAccessDaemon.SuperAccessResponse.HttpServerReady -> false
            }

            synchronized(cacheLock) {
                val newCache = AccessCache(request.pluginPath, result, System.currentTimeMillis())
                accessCache[request.pluginPath] = newCache
            }
        }
        server!!.broadcast(JacksonJsonSupport.ipcMapper.writeValueAsString(request))
        onRequestActivity?.invoke()
    }

    fun checkAccess(file: File): Boolean {
        synchronized(cacheLock) {
            if (accessCache.containsKey(file.absolutePath)) {
                val currentCache = accessCache[file.absolutePath]!!

                if (System.currentTimeMillis() - currentCache.timestamp < cacheTTLMillis) {
                    return currentCache.hasAccess
                }
            }
        }
        
        initIfNeeded()

        val lock = ReentrantLock()
        val condition = lock.newCondition()

        val check = SuperAccessDaemon.SuperAccessMessage.Check(file.absolutePath)

        var hasAccess = false

        server!!.addResponseReceiver(check.id) { response ->
            if(response is SuperAccessDaemon.SuperAccessResponse.Success) {
                hasAccess = true

                lock.withLock {
                    condition.signalAll()
                }
            } else if(response is SuperAccessDaemon.SuperAccessResponse.Failure) {
                hasAccess = false

                lock.withLock {
                    condition.signalAll()
                }
            }
        }

        server!!.broadcast(JacksonJsonSupport.ipcMapper.writeValueAsString(check))

        val signaled = lock.withLock {
            condition.await(5, TimeUnit.SECONDS)
        }
        if (!signaled) {
            server!!.removeResponseReceiver(check.id)
        }

        synchronized(cacheLock) {
            val newCache = AccessCache(file.absolutePath, hasAccess, System.currentTimeMillis())
            accessCache[file.absolutePath]  = newCache
        }

        return hasAccess
    }

    private class WsServer(
        val startLock: ReentrantLock,
        val startCondition: Condition,
        val autoacceptOnTrusted: Boolean,
        val prompter: SuperAccessPrompter,
        val daemonHttpToken: String?,
        val onStartupFailed: () -> Unit,
        val onHttpServerReady: (Int) -> Unit
    ) : WebSocketServer(InetSocketAddress("127.0.0.1", 0)) {
        // create an executor with 1 thread
        private val executor = Executors.newSingleThreadExecutor()

        val logger by loggerForThis()

        private val responseReceiverLock = Any()
        private val responseReceivers = ConcurrentHashMap<Int, ResponseReceiver>()

        private val pendingRequests = ConcurrentHashMap<Int, ResponseReceiver>()
        private var processRestarts = 0
        @Volatile
        private var shuttingDown = false

        // Notify all pending requests if the process dies
        private fun notifyPendingRequestsOfFailure() {
            val snapshot = pendingRequests.entries.toList()
            for ((key, value) in snapshot) {
                if (pendingRequests.remove(key, value)) {
                    synchronized(responseReceiverLock) {
                        responseReceivers.remove(key, value)
                    }
                    value(SuperAccessDaemon.SuperAccessResponse.Failure(key))
                }
            }
        }

        override fun onOpen(conn: WebSocket, p1: ClientHandshake?) {
            val hostString = conn.remoteSocketAddress.hostString
            if(hostString != "127.0.0.1" && hostString != "localhost" && hostString != "0.0.0.0") {
                logger.warn("Connection from ${conn.remoteSocketAddress} refused, only localhost connections are allowed")
                conn.close(1013, "Ipc does not allow connections incoming from non-localhost addresses")
                return
            }

            logger.info("SuperAccessDaemon is here.")

            processRestarts = 0

            startLock.withLock {
                startCondition.signalAll()
            }
        }

        override fun onClose(
            p0: WebSocket?,
            p1: Int,
            p2: String?,
            p3: Boolean
        ) {
            logger.info("SuperAccessDaemon is gone.")
            notifyPendingRequestsOfFailure() // Notify all waiting clients
        }

        override fun onMessage(ws: WebSocket, msg: String) {
            val response = JacksonJsonSupport.ipcMapper.readValue(msg, SuperAccessDaemon.SuperAccessResponse::class.java)

            if (response is SuperAccessDaemon.SuperAccessResponse.HttpServerReady) {
                onHttpServerReady(response.httpPort)
                return
            }

            pendingRequests.remove(response.id)
            val receiver = synchronized(responseReceiverLock) {
                responseReceivers.remove(response.id)
            }
            receiver?.invoke(response)
        }

        override fun onError(p0: WebSocket?, p1: Exception?) {
            logger.error("SuperAccessDaemon error", p1)
        }

        override fun onStart() {
            fun startProcess() {
                if (shuttingDown) return
                executor.submit {
                    if (shuttingDown) return@submit
                    logger.info("Starting SuperAccessDaemon on port $port")

                    val daemonArgs = buildList {
                        add(port.toString())
                        add(autoacceptOnTrusted.toString())
                        addAll(prompter.toDaemonArgs())
                        if (daemonHttpToken != null) add(daemonHttpToken)
                    }

                    val exitCode = JavaProcess.exec(
                        SuperAccessDaemon::class.java,
                        JavaProcess.SLF4JIOReceiver(logger),
                        listOf("-Dlog4j.configurationFile=log4j2_nofile.xml"),
                        daemonArgs
                    )

                    if (shuttingDown) return@submit

                    if(processRestarts == 6) {
                        logger.error("SuperAccessDaemon restarted too many times, aborting.")
                        onStartupFailed()
                        startLock.withLock {
                            startCondition.signalAll()
                        }
                        return@submit
                    }

                    logger.error("SuperAccessDaemon exited with code $exitCode, restarting...")
                    processRestarts++
                    startProcess() // restart the process
                }
            }

            startProcess()
        }

        fun addResponseReceiver(id: Int, receiver: ResponseReceiver) {
            pendingRequests[id] = receiver

            synchronized(responseReceiverLock) {
                responseReceivers[id] = receiver
            }
        }

        fun removeResponseReceiver(id: Int) {
            pendingRequests.remove(id)
            synchronized(responseReceiverLock) {
                responseReceivers.remove(id)
            }
        }

        fun shutdown() {
            shuttingDown = true
            notifyPendingRequestsOfFailure()
            runCatching { stop(500) }
            executor.shutdownNow()
        }
    }

}
