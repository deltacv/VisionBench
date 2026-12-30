/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.recovery

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import org.deltacv.eocvsim.plugin.api.RecoveryEntry
import org.slf4j.LoggerFactory
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import kotlin.system.exitProcess

internal data class DaemonCommand(
    val op: String,
    val dir: String? = null,
    val file: String? = null,
    val entry: RecoveryEntry? = null
)

/**
 * Out-of-process recovery daemon started lazily by [RecoveryManager].
 *
 * Reads newline-delimited JSON commands from stdin and atomically persists
 * or removes recovery snapshots under `~/.eocvsim/recovery/`.
 */
object RecoveryDaemonMain {
    private val logger = LoggerFactory.getLogger(RecoveryDaemonMain::class.java)
    private val mapper = ObjectMapper().registerKotlinModule()

    @JvmStatic
    fun main(args: Array<String>) {
        System.setProperty("apple.awt.UIElement", "true")
        logger.info("VisionBench RecoveryDaemon started")

        val reader = BufferedReader(InputStreamReader(System.`in`, StandardCharsets.UTF_8))
        while (true) {
            val line = try {
                reader.readLine()
            } catch (e: Exception) {
                logger.warn("RecoveryDaemon stdin read error, exiting", e)
                break
            } ?: break // EOF: parent process exited or crashed

            if (line.isBlank()) continue

            val cmd = try {
                mapper.readValue(line, DaemonCommand::class.java)
            } catch (e: Exception) {
                logger.warn("Invalid recovery daemon command: {}", e.message)
                continue
            }

            when (cmd.op) {
                "RECORD" -> handleRecord(cmd)
                "CLEAR" -> handleClear(cmd)
                "SHUTDOWN" -> {
                    logger.info("RecoveryDaemon received SHUTDOWN, exiting cleanly")
                    exitProcess(0)
                }
            }
        }
        logger.info("RecoveryDaemon parent stream closed, exiting")
    }

    private fun handleRecord(cmd: DaemonCommand) {
        val dirPath = cmd.dir ?: return
        val fileName = cmd.file ?: return
        val entry = cmd.entry ?: return

        try {
            val dir = Paths.get(dirPath)
            Files.createDirectories(dir)
            val target = dir.resolve(fileName)
            val tmp = dir.resolve("$fileName.tmp")
            Files.writeString(tmp, mapper.writeValueAsString(entry), StandardCharsets.UTF_8)
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: Exception) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Exception) {
            logger.error("Failed to persist recovery snapshot {}/{}", dirPath, fileName, e)
        }
    }

    private fun handleClear(cmd: DaemonCommand) {
        val dirPath = cmd.dir ?: return
        val fileName = cmd.file ?: return

        try {
            val target = Paths.get(dirPath, fileName)
            Files.deleteIfExists(target)
        } catch (e: Exception) {
            logger.warn("Failed to delete recovery snapshot {}/{}", dirPath, fileName, e)
        }
    }
}
