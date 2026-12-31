/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.test

import com.github.serivesmejia.eocvsim.recovery.RecoveryManager
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.deltacv.eocvsim.plugin.api.RecoveryEntry
import org.deltacv.eocvsim.plugin.api.RecoveryHandler
import java.io.File
import java.nio.file.Files

class RecoveryManagerTest : StringSpec({

    "lazy daemon starts only on recordSnapshot and supports recover and discard" {
        val tempDir = Files.createTempDirectory("recovery-test").toFile()
        val recoveryRoot = File(tempDir, "recovery")
        val workspaceDir = File(tempDir, "workspace").apply { mkdirs() }
        val manager = RecoveryManager(rootDir = recoveryRoot)

        try {
            // Scanning on startup/workspace open must NOT spawn the daemon
            manager.scanPending(workspaceDir).shouldBeEmpty()
            manager.isDaemonRunning().shouldBeFalse()

            // Recording a snapshot lazily starts the out-of-process daemon
            manager.recordSnapshot(
                ownerNamespace = "org.deltacv.visiongraph",
                originalPath = "pipelines/Sample.paperproj",
                label = "Sample.paperproj",
                contentHash = "abc123",
                payload = """{"name":"Sample.paperproj"}""",
                workspaceDir = workspaceDir
            )
            manager.isDaemonRunning().shouldBeTrue()

            // Wait briefly for the daemon process to flush the snapshot file to disk
            var pending: List<RecoveryEntry> = emptyList()
            val deadline = System.currentTimeMillis() + 15_000L
            while (System.currentTimeMillis() < deadline) {
                pending = manager.scanPending(workspaceDir)
                if (pending.isNotEmpty()) break
                Thread.sleep(50)
            }

            pending.shouldHaveSize(1)
            val entry = pending.first()
            entry.ownerNamespace shouldBe "org.deltacv.visiongraph"
            entry.originalPath shouldBe "pipelines/Sample.paperproj"
            entry.label shouldBe "Sample.paperproj"

            var recoveredEntry: RecoveryEntry? = null
            manager.registerHandler("org.deltacv.visiongraph", object : RecoveryHandler {
                override fun onRecover(entry: RecoveryEntry): Boolean {
                    recoveredEntry = entry
                    return true
                }
            })

            manager.recover(entry.id, workspaceDir).shouldBeTrue()
            recoveredEntry?.id shouldBe entry.id
            manager.scanPending(workspaceDir).shouldBeEmpty()

            // Default fallback file recovery + clear
            manager.recordSnapshot(
                ownerNamespace = "visionbench.editor",
                originalPath = "TeamCode/MyPipeline.java",
                label = "MyPipeline.java",
                contentHash = "def456",
                payload = "public class MyPipeline {}",
                workspaceDir = workspaceDir
            )
            var secondPending: List<RecoveryEntry> = emptyList()
            val deadline2 = System.currentTimeMillis() + 15_000L
            while (System.currentTimeMillis() < deadline2) {
                secondPending = manager.scanPending(workspaceDir)
                if (secondPending.isNotEmpty()) break
                Thread.sleep(50)
            }
            secondPending.shouldHaveSize(1)
            manager.recover(secondPending.first().id, workspaceDir).shouldBeTrue()
            File(workspaceDir, "TeamCode/MyPipeline.java").readText() shouldBe "public class MyPipeline {}"
            manager.scanPending(workspaceDir).shouldBeEmpty()
        } finally {
            manager.destroy()
            tempDir.deleteRecursively()
        }
    }
})
