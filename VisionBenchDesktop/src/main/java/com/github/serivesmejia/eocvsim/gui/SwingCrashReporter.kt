/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui

import com.github.serivesmejia.eocvsim.util.exception.handling.CrashReportOutputMain
import com.github.serivesmejia.eocvsim.util.ports.CrashReporter
import java.io.File
import javax.swing.JOptionPane
import javax.swing.SwingUtilities

class SwingCrashReporter(private val dialogFactory: DialogFactory) : CrashReporter {
    override fun reportCrash(crash: String, headerText: String?) {
        val launchedExternal = runCatching {
            val tempFile = File.createTempFile("eocvsim-crash-", ".log").apply {
                writeText(crash, Charsets.UTF_8)
            }
            val javaBin = ProcessHandle.current().info().command().orElse(
                File(System.getProperty("java.home"), "bin/java").absolutePath
            )
            val classpath = System.getProperty("java.class.path")
            val cmd = mutableListOf(
                javaBin,
                "-cp", classpath,
                CrashReportOutputMain::class.java.name,
                "-p", tempFile.absolutePath
            )
            if (!headerText.isNullOrBlank()) {
                cmd.add("--header")
                cmd.add(headerText)
            }
            ProcessBuilder(cmd)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            true
        }.getOrDefault(false)

        if (launchedExternal) return

        val showDialog = Runnable {
            if (headerText != null) {
                dialogFactory.instantiateCrashReport(crash = crash, headerText = headerText)
            } else {
                dialogFactory.instantiateCrashReport(crash = crash)
            }
        }
        if (SwingUtilities.isEventDispatchThread()) {
            showDialog.run()
        } else {
            runCatching { SwingUtilities.invokeAndWait(showDialog) }
        }
    }

    override fun showInstanceAlreadyRunning(message: String) {
        JOptionPane.showMessageDialog(
            null,
            message,
            "Error",
            JOptionPane.ERROR_MESSAGE
        )
    }
}
