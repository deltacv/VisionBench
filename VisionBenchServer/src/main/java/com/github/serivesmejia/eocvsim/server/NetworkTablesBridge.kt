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
import org.deltacv.visionbench.pipeline.FrameContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import org.wpilib.networktables.BooleanArrayPublisher
import org.wpilib.networktables.BooleanPublisher
import org.wpilib.networktables.DoubleArrayPublisher
import org.wpilib.networktables.DoublePublisher
import org.wpilib.networktables.IntegerArrayPublisher
import org.wpilib.networktables.IntegerPublisher
import org.wpilib.networktables.NetworkTableInstance
import org.wpilib.networktables.Publisher
import org.wpilib.networktables.RawPublisher
import org.wpilib.networktables.StringArrayPublisher
import org.wpilib.networktables.StringPublisher
import org.wpilib.networktables.StringSubscriber
import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.KClass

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
    private val exportsTable = table.getSubTable("exports")

    private class CachedPublisher(
        val type: KClass<out FrameContext.ExportedValue>,
        val publisher: Publisher
    )

    private val exportPublishers = ConcurrentHashMap<String, CachedPublisher>()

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

        pipelineManager.onFrameExport.attachPayload { exports ->
            if (closed) return@attachPayload
            for ((key, value) in exports) {
                publishExport(key, value)
            }
        }

        pipelineManager.onUpdate {
            if (closed) return@onUpdate
            val now = System.currentTimeMillis()
            if (now - lastMetricsPublishMs >= 100) {
                lastMetricsPublishMs = now
                fpsPub.set(stats.avgFps.toDouble())
                pipelineMsPub.set(stats.avgPipelineTime.toDouble())
                overheadMsPub.set(stats.avgOverheadTime.toDouble())
                activePipelinePub.set(pipelineManager.currentPipelineName)
                activeSourcePub.set(inputSourceManager.currentInputSource?.name ?: "")
                pausedPub.set(pipelineManager.paused)
            }

            val requested = requestedPipelineSub.get()
            if (requested.isNotBlank() && requested != lastRequestedPipeline) {
                lastRequestedPipeline = requested
                if (pipelineManager.activeControlInfo == null) {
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
    }

    private fun publishExport(key: String, exported: FrameContext.ExportedValue) {
        val existing = exportPublishers[key]
        if (existing != null && existing.type != exported::class) {
            existing.publisher.close()
            exportPublishers.remove(key, existing)
        }

        val entry = exportPublishers.computeIfAbsent(key) {
            val pub: Publisher = when (exported) {
                is FrameContext.ExportedValue.BooleanVal -> exportsTable.getBooleanTopic(key).publish()
                is FrameContext.ExportedValue.IntVal -> exportsTable.getIntegerTopic(key).publish()
                is FrameContext.ExportedValue.DoubleVal -> exportsTable.getDoubleTopic(key).publish()
                is FrameContext.ExportedValue.StringVal -> exportsTable.getStringTopic(key).publish()
                is FrameContext.ExportedValue.BooleanArrayVal -> exportsTable.getBooleanArrayTopic(key).publish()
                is FrameContext.ExportedValue.IntArrayVal -> exportsTable.getIntegerArrayTopic(key).publish()
                is FrameContext.ExportedValue.DoubleArrayVal -> exportsTable.getDoubleArrayTopic(key).publish()
                is FrameContext.ExportedValue.StringArrayVal -> exportsTable.getStringArrayTopic(key).publish()
                is FrameContext.ExportedValue.RawVal -> exportsTable.getRawTopic(key).publish("raw")
            }
            CachedPublisher(exported::class, pub)
        }

        when (exported) {
            is FrameContext.ExportedValue.BooleanVal -> (entry.publisher as BooleanPublisher).set(exported.value)
            is FrameContext.ExportedValue.IntVal -> (entry.publisher as IntegerPublisher).set(exported.value)
            is FrameContext.ExportedValue.DoubleVal -> (entry.publisher as DoublePublisher).set(exported.value)
            is FrameContext.ExportedValue.StringVal -> (entry.publisher as StringPublisher).set(exported.value)
            is FrameContext.ExportedValue.BooleanArrayVal -> (entry.publisher as BooleanArrayPublisher).set(exported.value)
            is FrameContext.ExportedValue.IntArrayVal -> (entry.publisher as IntegerArrayPublisher).set(exported.value)
            is FrameContext.ExportedValue.DoubleArrayVal -> (entry.publisher as DoubleArrayPublisher).set(exported.value)
            is FrameContext.ExportedValue.StringArrayVal -> (entry.publisher as StringArrayPublisher).set(exported.value)
            is FrameContext.ExportedValue.RawVal -> (entry.publisher as RawPublisher).set(exported.value)
        }
    }

    @Volatile
    private var closed = false

    @Volatile
    private var lastMetricsPublishMs = 0L

    override fun close() {
        closed = true
        exportPublishers.values.forEach { it.publisher.close() }
        exportPublishers.clear()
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
