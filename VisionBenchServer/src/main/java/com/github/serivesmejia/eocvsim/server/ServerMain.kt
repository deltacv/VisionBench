/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.server

import com.github.serivesmejia.eocvsim.EOCVSim
import com.github.serivesmejia.eocvsim.eocvSimEngineModule
import com.github.serivesmejia.eocvsim.eocvSimHeadlessModule
import com.github.serivesmejia.eocvsim.pipeline.PipelineSource
import com.github.serivesmejia.eocvsim.util.ports.SuperAccessPrompter
import com.github.serivesmejia.eocvsim.util.ports.WebProxyRegistry
import org.deltacv.eocvsim.plugin.api.EOCVSimApi
import org.koin.core.context.GlobalContext
import org.koin.dsl.module
import picocli.CommandLine
import java.io.File
import java.nio.file.Paths
import kotlin.system.exitProcess

object ServerMain {
    @JvmStatic
    fun main(args: Array<String>) {
        System.setProperty("java.awt.headless", "true")

        val result = CommandLine(VisionBenchServerCommand())
            .setCaseInsensitiveEnumValuesAllowed(true)
            .execute(*args)

        exitProcess(result)
    }
}

@CommandLine.Command(name = "visionbench-server", mixinStandardHelpOptions = true)
class VisionBenchServerCommand : Runnable {

    @CommandLine.Option(names = ["-p", "--port"], description = ["HTTP/WebSocket server port (default: 5800)"])
    var httpPort: Int = 5800

    @CommandLine.Option(names = ["--mjpeg-port"], description = ["cscore MJPEG stream port (default: 1181)"])
    var mjpegPort: Int = 1181

    @CommandLine.Option(names = ["--nt-team"], description = ["FRC team number for NetworkTables 4 client (optional)"])
    var ntTeam: Int? = null

    @CommandLine.Option(names = ["--nt-server"], description = ["NetworkTables 4 server host (optional; starts local NT server if omitted)"])
    var ntServer: String? = null

    @CommandLine.Option(names = ["--no-overlay"], description = ["Disable Skia/Canvas overlays for lowest latency raw pipeline streaming"])
    var noOverlay: Boolean = false

    @CommandLine.Option(names = ["--remote-only-superaccess"], description = ["Reject SuperAccess approval/pending requests coming from localhost (127.0.0.1 / ::1)"])
    var remoteOnlySuperAccess: Boolean = false

    @CommandLine.Option(names = ["-w", "--workspace"], description = ["Workspace path to use during this run"])
    var workspacePath: String? = null

    @CommandLine.Option(names = ["--pipeline"], description = ["Initial pipeline to select on startup"])
    var initialPipeline: String? = null

    @CommandLine.Option(names = ["-s", "--source"], description = ["Source of the initial pipeline (CLASSPATH or COMPILED)"])
    var initialPipelineSource: PipelineSource = PipelineSource.CLASSPATH

    @CommandLine.Option(
        names = ["--dev-plugin"],
        description = ["Loads a plugin JAR directly in dev mode, overriding installed or embedded copies of the same plugin (repeatable)"]
    )
    var devPluginPaths: List<String> = emptyList()

    override fun run() {
        val parameters = EOCVSim.Parameters().apply {
            if (workspacePath != null) {
                var file = File(workspacePath!!)
                if (!file.exists()) {
                    file = Paths.get(System.getProperty("user.dir"), workspacePath!!).toFile()
                }
                initialWorkspace = file
            }
            if (initialPipeline != null) {
                initialPipelineName = initialPipeline
                initialPipelineSource = this@VisionBenchServerCommand.initialPipelineSource
            }
            try {
                devPlugins = EOCVSim.Parameters.resolveDevPlugins(devPluginPaths)
            } catch (e: IllegalArgumentException) {
                System.err.println(e.message)
                exitProcess(1)
            }
        }

        val server = VisionBenchServer(
            httpPort = httpPort,
            mjpegPort = mjpegPort,
            ntTeam = ntTeam,
            ntServer = ntServer,
            initialOverlayEnabled = !noOverlay,
            remoteOnlySuperAccess = remoteOnlySuperAccess
        )

        GlobalContext.startKoin {
            modules(
                eocvSimEngineModule,
                eocvSimHeadlessModule,
                module {
                    single { parameters }
                    single { server }
                    single<WebProxyRegistry> { server }
                    single<SuperAccessPrompter> { SuperAccessPrompter.Http }
                    single { EOCVSimApi.RuntimeMode.SERVER }
                }
            )
        }

        Runtime.getRuntime().addShutdownHook(Thread {
            server.close()
        })

        server.start()
        GlobalContext.get().get<EOCVSim>().start()
    }
}
