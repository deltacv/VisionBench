/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.util.exception.handling

import com.formdev.flatlaf.intellijthemes.FlatArcDarkIJTheme
import com.github.serivesmejia.eocvsim.BuildInfoVersionProvider
import com.github.serivesmejia.eocvsim.gui.dialog.CrashReportOutput
import com.github.serivesmejia.eocvsim.util.SysUtil
import picocli.CommandLine
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.io.File
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

object CrashReportOutputMain {
    @CommandLine.Command(name = "report", mixinStandardHelpOptions = true, versionProvider = BuildInfoVersionProvider::class)
    private class CrashReportOutputCommandInterface : Runnable {
        @CommandLine.Option(names = ["-p", "--path"], description = ["Specifies the path where the crash report was saved"])
        @JvmField var crashReportPath: String? = null

        @CommandLine.Option(names = ["--header"], description = ["Optional header text to display"])
        @JvmField var headerText: String? = null

        override fun run() {
            if (crashReportPath == null || crashReportPath!!.isEmpty()) {
                System.err.println("Crash report path is required (-p or --path)")
                exitProcess(1)
            }

            val file = File(crashReportPath!!)
            if (!file.exists()) {
                System.err.println("Crash report file not found: $crashReportPath")
                exitProcess(1)
            }

            try {
                val crashContent = SysUtil.loadFileStr(file)
                SwingUtilities.invokeAndWait {
                    FlatArcDarkIJTheme.setup()
                    val dialog = CrashReportOutput(crashContent ?: "", headerText)
                    dialog.output.addWindowListener(object : WindowAdapter() {
                        override fun windowClosed(e: WindowEvent) {
                            exitProcess(0)
                        }
                    })
                }
            } catch (e: Exception) {
                System.err.println("Failed to display crash report: ${e.message}")
                e.printStackTrace()
                exitProcess(1)
            }
        }
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val exitCode = CommandLine(CrashReportOutputCommandInterface()).execute(*args)
        if (exitCode != 0) {
            exitProcess(exitCode)
        }
    }
}
