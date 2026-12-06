/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.output

import com.github.serivesmejia.eocvsim.config.ConfigManager
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.util.SysUtil
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import org.deltacv.common.util.loggerForThis
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import java.io.File

class RecordingManager : KoinComponent {

    val configManager: ConfigManager by inject()
    val pipelineManager: PipelineManager by inject()
    val onMainUpdate: EventHandler by inject(named("onMainLoop"))

    private val logger by loggerForThis()

    val onRecordingStart = EventHandler("RecordingManager-OnStart")
    val onRecordingStop = EventHandler("RecordingManager-OnStop")

    var currentRecordingSession: VideoRecordingSession? = null
        private set

    fun isCurrentlyRecording() = currentRecordingSession != null

    fun startRecordingSession() {
        if (currentRecordingSession == null) {
            currentRecordingSession = VideoRecordingSession(
                configManager.config.videoRecordingFps.fps.toDouble(), configManager.config.videoRecordingSize
            )

            currentRecordingSession!!.startRecordingSession()

            logger.info("Recording session started")

            pipelineManager.pipelineOutputPosters.add(currentRecordingSession!!.matPoster)
            onRecordingStart.run()
        }
    }

    /**
     * Stops the active recording session and returns it so the caller (UI or headless server)
     * can save it via [finishRecordingSave].
     */
    fun stopRecordingSession(): VideoRecordingSession? {
        val session = currentRecordingSession ?: return null

        session.stopRecordingSession()
        pipelineManager.pipelineOutputPosters.remove(session.matPoster)
        logger.info("Recording session stopped")
        onRecordingStop.run()

        return session
    }

    fun stopRecordingSession(targetFile: File?) {
        val session = stopRecordingSession() ?: return
        finishRecordingSave(session, targetFile)
    }

    fun finishRecordingSave(session: VideoRecordingSession, targetFile: File?) {
        onMainUpdate.once {
            if (targetFile != null) {
                var correctedFile = targetFile
                val extension = SysUtil.getExtensionByStringHandling(targetFile.name)
                if (!extension.isPresent || extension.get() != "avi") {
                    correctedFile = File(targetFile.absolutePath + ".avi")
                }

                session.saveTo(correctedFile)
            }

            if (currentRecordingSession === session) {
                currentRecordingSession = null
            }
        }
    }

}
