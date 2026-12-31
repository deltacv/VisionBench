/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.recovery

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.workspace.WorkspaceManager
import org.deltacv.common.util.loggerForThis
import org.deltacv.eocvsim.plugin.api.RecoveryEntry
import org.deltacv.eocvsim.plugin.api.RecoveryHandler
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.BufferedWriter
import java.io.File
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Host-side coordinator for VisionBench's lazy, standardized crash/unsaved-state recovery.
 *
 * - Scanning pending recoveries reads `~/.eocvsim/recovery/<workspaceHash>/` directly from disk
 *   without spawning any external process.
 * - The out-of-process [RecoveryDaemonMain] JVM is started lazily only on the first [recordSnapshot] call.
 */
class RecoveryManager(
    private val rootDir: File = File(System.getProperty("user.home"), ".eocvsim/recovery")
) : KoinComponent {

    private val logger by loggerForThis()
    private val workspaceManager: WorkspaceManager by inject()
    private val mapper = ObjectMapper().registerKotlinModule()

    val onPendingChanged = EventHandler("RecoveryPendingChanged")

    private val handlers = ConcurrentHashMap<String, RecoveryHandler>()

    private val daemonLock = Any()
    private var daemonProcess: Process? = null
    private var daemonWriter: BufferedWriter? = null

    @Volatile
    private var shuttingDown = false

    private val shutdownHook = Thread({
        shutdown()
    }, "VisionBench-RecoveryShutdown")

    init {
        Runtime.getRuntime().addShutdownHook(shutdownHook)
    }

    fun destroy() {
        runCatching { Runtime.getRuntime().removeShutdownHook(shutdownHook) }
        shutdown()
    }

    fun currentWorkspacePath(workspaceDir: File? = null): String {
        val dir = workspaceDir ?: workspaceManager.workspaceFile
        return runCatching { dir.canonicalPath }.getOrElse { dir.absolutePath }
    }

    fun registerHandler(ownerNamespace: String, handler: RecoveryHandler) {
        handlers[ownerNamespace] = handler
    }

    fun unregisterHandler(ownerNamespace: String) {
        handlers.remove(ownerNamespace)
    }

    fun recordSnapshot(
        ownerNamespace: String,
        originalPath: String,
        label: String,
        contentHash: String,
        payload: String,
        workspaceDir: File? = null
    ) {
        val wsPath = currentWorkspacePath(workspaceDir)
        val normalizedPath = normalizePath(originalPath)
        val entryId = computeEntryId(ownerNamespace, wsPath, normalizedPath)
        val entry = RecoveryEntry(
            id = entryId,
            ownerNamespace = ownerNamespace,
            workspacePath = wsPath,
            originalPath = normalizedPath,
            label = label,
            timestamp = System.currentTimeMillis(),
            contentHash = contentHash,
            payload = payload
        )

        val dir = workspaceRecoveryDir(wsPath)
        val fileName = "$entryId.json"
        val cmd = DaemonCommand(op = "RECORD", dir = dir.absolutePath, file = fileName, entry = entry)

        if (!sendToDaemonLazy(cmd)) {
            writeEntryDirect(dir, fileName, entry)
        }
    }

    fun clearSnapshot(
        ownerNamespace: String,
        originalPath: String,
        workspaceDir: File? = null
    ) {
        val wsPath = currentWorkspacePath(workspaceDir)
        val normalizedPath = normalizePath(originalPath)
        val entryId = computeEntryId(ownerNamespace, wsPath, normalizedPath)
        clearByFile(workspaceRecoveryDir(wsPath), "$entryId.json")
    }

    fun clearAllForOwner(ownerNamespace: String, workspaceDir: File? = null) {
        val wsPath = currentWorkspacePath(workspaceDir)
        val entries = scanPending(workspaceDir).filter { it.ownerNamespace == ownerNamespace }
        if (entries.isEmpty()) return
        val dir = workspaceRecoveryDir(wsPath)
        for (entry in entries) {
            clearByFile(dir, "${entry.id}.json", notify = false)
        }
        onPendingChanged.run()
    }

    fun scanPending(workspaceDir: File? = null): List<RecoveryEntry> {
        val wsPath = currentWorkspacePath(workspaceDir)
        val dir = workspaceRecoveryDir(wsPath)
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return emptyList()
        val entries = mutableListOf<RecoveryEntry>()
        for (file in files) {
            val parsed = runCatching {
                mapper.readValue(file, RecoveryEntry::class.java)
            }.getOrNull()
            if (parsed != null) {
                entries.add(parsed)
            }
        }
        return entries.sortedByDescending { it.timestamp }
    }

    fun recover(entryId: String, workspaceDir: File? = null): Boolean {
        val wsPath = currentWorkspacePath(workspaceDir)
        val entry = scanPending(workspaceDir).firstOrNull { it.id == entryId } ?: return false
        val handler = handlers[entry.ownerNamespace]

        val recovered = if (handler != null) {
            runCatching { handler.onRecover(entry) }
                .onFailure { logger.warn("Recovery handler failed for {}", entry.ownerNamespace, it) }
                .getOrDefault(false)
        } else {
            recoverDefaultFile(entry, workspaceDir ?: workspaceManager.workspaceFile)
        }

        if (recovered) {
            clearByFile(workspaceRecoveryDir(wsPath), "${entry.id}.json")
        }
        return recovered
    }

    fun discard(entryId: String, workspaceDir: File? = null): Boolean {
        val wsPath = currentWorkspacePath(workspaceDir)
        val entry = scanPending(workspaceDir).firstOrNull { it.id == entryId } ?: return false
        val handler = handlers[entry.ownerNamespace]
        if (handler != null) {
            runCatching { handler.onDiscard(entry) }
                .onFailure { logger.warn("Recovery discard handler failed for {}", entry.ownerNamespace, it) }
        }
        clearByFile(workspaceRecoveryDir(wsPath), "${entry.id}.json")
        return true
    }

    fun isDaemonRunning(): Boolean = synchronized(daemonLock) {
        daemonProcess?.isAlive == true
    }

    fun shutdown() {
        shuttingDown = true
        synchronized(daemonLock) {
            val proc = daemonProcess ?: return
            val writer = daemonWriter
            daemonProcess = null
            daemonWriter = null

            runCatching {
                if (writer != null) {
                    writer.write(mapper.writeValueAsString(DaemonCommand(op = "SHUTDOWN")))
                    writer.newLine()
                    writer.flush()
                    writer.close()
                }
            }

            runCatching {
                if (!proc.waitFor(500, TimeUnit.MILLISECONDS)) {
                    proc.destroy()
                }
            }
        }
    }

    private fun clearByFile(dir: File, fileName: String, notify: Boolean = true) {
        val target = File(dir, fileName)
        val existed = target.exists()

        val sent = synchronized(daemonLock) {
            val proc = daemonProcess
            val writer = daemonWriter
            if (proc != null && proc.isAlive && writer != null) {
                runCatching {
                    writer.write(mapper.writeValueAsString(DaemonCommand(op = "CLEAR", dir = dir.absolutePath, file = fileName)))
                    writer.newLine()
                    writer.flush()
                    true
                }.getOrDefault(false)
            } else {
                false
            }
        }

        // Also delete locally so immediate scanPending() sees the removal synchronously
        if (target.exists()) {
            runCatching { Files.deleteIfExists(target.toPath()) }
        }

        if (notify && (existed || sent)) {
            onPendingChanged.run()
        }
    }

    private fun sendToDaemonLazy(cmd: DaemonCommand): Boolean {
        if (shuttingDown) return false
        synchronized(daemonLock) {
            for (attempt in 0..1) {
                if (!ensureDaemonStartedLocked()) return false
                val writer = daemonWriter ?: continue
                val ok = runCatching {
                    writer.write(mapper.writeValueAsString(cmd))
                    writer.newLine()
                    writer.flush()
                    true
                }.getOrDefault(false)
                if (ok) return true
                // Pipe broke; reset and retry once
                closeDaemonLocked()
            }
            return false
        }
    }

    private fun ensureDaemonStartedLocked(): Boolean {
        if (daemonProcess?.isAlive == true && daemonWriter != null) return true
        closeDaemonLocked()

        return try {
            val javaBin = resolveJavaBinary()
            val classpath = resolveDaemonClasspath()
            val args = mutableListOf(
                javaBin,
                "-Djava.awt.headless=true",
                "-Dapple.awt.UIElement=true",
                "-cp",
                classpath,
                RecoveryDaemonMain::class.java.name
            )

            logger.info("Lazily starting VisionBench RecoveryDaemon process")
            val process = ProcessBuilder(args)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start()

            daemonProcess = process
            daemonWriter = BufferedWriter(OutputStreamWriter(process.outputStream, StandardCharsets.UTF_8))
            true
        } catch (e: Exception) {
            logger.warn("Failed to start RecoveryDaemon process, using direct disk persistence", e)
            false
        }
    }

    private fun closeDaemonLocked() {
        runCatching { daemonWriter?.close() }
        daemonWriter = null
        runCatching { daemonProcess?.destroy() }
        daemonProcess = null
    }

    private fun writeEntryDirect(dir: File, fileName: String, entry: RecoveryEntry) {
        runCatching {
            Files.createDirectories(dir.toPath())
            val target = Paths.get(dir.absolutePath, fileName)
            val tmp = Paths.get(dir.absolutePath, "$fileName.tmp")
            Files.writeString(tmp, mapper.writeValueAsString(entry), StandardCharsets.UTF_8)
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
        }.onFailure {
            logger.warn("Failed direct recovery write for {}/{}", dir.absolutePath, fileName, it)
        }
    }

    private fun recoverDefaultFile(entry: RecoveryEntry, workspaceDir: File?): Boolean {
        if (workspaceDir == null) return false
        val rel = entry.originalPath.trimStart('/')
        if (rel.isBlank()) return false
        val basePath = workspaceDir.toPath().toAbsolutePath().normalize()
        val targetPath = basePath.resolve(rel).normalize()
        if (!targetPath.startsWith(basePath) || targetPath == basePath) return false
        val target = targetPath.toFile()
        return runCatching {
            target.parentFile?.mkdirs()
            target.writeText(entry.payload, StandardCharsets.UTF_8)
            true
        }.getOrDefault(false)
    }

    private fun workspaceRecoveryDir(wsPath: String): File {
        val wsHash = sha256Hex(wsPath).take(16)
        return File(rootDir, wsHash)
    }

    private fun computeEntryId(ownerNamespace: String, wsPath: String, normalizedPath: String): String =
        sha256Hex("$ownerNamespace\n$wsPath\n$normalizedPath").take(24)

    private fun normalizePath(path: String): String =
        path.replace('\\', '/').trimStart('/')

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun resolveDaemonClasspath(): String {
        val entries = LinkedHashSet<String>()
        System.getProperty("java.class.path")
            ?.split(File.pathSeparator)
            ?.filter { it.isNotBlank() }
            ?.forEach { entries.add(it) }

        var cl: ClassLoader? = RecoveryManager::class.java.classLoader
        while (cl != null) {
            if (cl is java.net.URLClassLoader) {
                for (url in cl.urLs) {
                    runCatching { File(url.toURI()).absolutePath }.getOrNull()?.let { entries.add(it) }
                }
            }
            cl = cl.parent
        }
        return entries.joinToString(File.pathSeparator)
    }

    private fun resolveJavaBinary(): String {
        val javaHome = System.getProperty("java.home")
        val isWindows = System.getProperty("os.name", "").lowercase().contains("win")
        val candidate = File(javaHome, if (isWindows) "bin/java.exe" else "bin/java")
        return if (candidate.exists()) candidate.absolutePath else "java"
    }
}
