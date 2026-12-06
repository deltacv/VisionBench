/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.server

import com.github.serivesmejia.eocvsim.input.InputSourceManager
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import org.deltacv.common.pipeline.PipelineStatisticsCalculator
import org.deltacv.common.util.loggerForThis
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import org.wpilib.networktables.BooleanPublisher
import org.wpilib.networktables.DoublePublisher
import org.wpilib.networktables.NetworkTableInstance
import org.wpilib.networktables.StringPublisher
import org.wpilib.networktables.StringSubscriber

/**
 * Publishes pipeline metrics and active state to WPILib NetworkTables 4 (`ntcore`)
 * and listens for remote pipeline selection requests from robot code.
 */
class NetworkTablesBridge(
    private val teamNumber: Int? = null,
    private val serverAddress: String? = null
) : KoinComponent, AutoCloseable {

    private val logger by loggerForThis()
    private val pipelineManager: PipelineManager by inject()
    private val inputSourceManager: InputSourceManager by inject()
    private val stats: PipelineStatisticsCalculator by inject()
    private val onMainLoop: EventHandler by inject(named("onMainLoop"))

    private val ntInstance = NetworkTableInstance.getDefault()
    private val table = ntInstance.getTable("VisionBench")

    private val fpsPub: DoublePublisher = table.getDoubleTopic("fps").publish()
    private val pipelineMsPub: DoublePublisher = table.getDoubleTopic("pipelineMs").publish()
    private val overheadMsPub: DoublePublisher = table.getDoubleTopic("overheadMs").publish()
    private val activePipelinePub: StringPublisher = table.getStringTopic("activePipeline").publish()
    private val activeSourcePub: StringPublisher = table.getStringTopic("activeSource").publish()
    private val pausedPub: BooleanPublisher = table.getBooleanTopic("isPaused").publish()

    private val requestedPipelineSub: StringSubscriber = table.getStringTopic("requestedPipeline").subscribe("")
    private var lastRequestedPipeline = ""

    fun start() {
        when {
            !serverAddress.isNullOrBlank() -> {
                ntInstance.startClient("VisionBenchServer")
                ntInstance.setServer(serverAddress)
                logger.info("NetworkTables 4 client connecting to {}", serverAddress)
            }
            teamNumber != null && teamNumber > 0 -> {
                ntInstance.startClient("VisionBenchServer")
                ntInstance.setServerTeam(teamNumber)
                logger.info("NetworkTables 4 client connecting to team {}", teamNumber)
            }
            else -> {
                ntInstance.startServer()
                logger.info("NetworkTables 4 server started locally")
            }
        }

        pipelineManager.onUpdate {
            fpsPub.set(stats.avgFps.toDouble())
            pipelineMsPub.set(stats.avgPipelineTime.toDouble())
            overheadMsPub.set(stats.avgOverheadTime.toDouble())
            activePipelinePub.set(pipelineManager.currentPipelineName)
            activeSourcePub.set(inputSourceManager.currentInputSource?.name ?: "")
            pausedPub.set(pipelineManager.paused)

            val requested = requestedPipelineSub.get()
            if (requested.isNotBlank() && requested != lastRequestedPipeline) {
                lastRequestedPipeline = requested
                val idx = pipelineManager.pipelines.indexOfFirst {
                    it.clazz.simpleName == requested || it.clazz.name == requested
                }
                if (idx >= 0 && idx != pipelineManager.currentPipelineIndex) {
                    onMainLoop.once {
                        pipelineManager.changePipeline(idx)
                    }
                }
            }
        }
    }

    override fun close() {
        fpsPub.close()
        pipelineMsPub.close()
        overheadMsPub.close()
        activePipelinePub.close()
        activeSourcePub.close()
        pausedPub.close()
        requestedPipelineSub.close()
        ntInstance.stopClient()
        ntInstance.stopServer()
    }
}
