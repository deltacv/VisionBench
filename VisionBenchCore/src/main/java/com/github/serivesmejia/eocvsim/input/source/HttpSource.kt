/*
 * Copyright (c) 2025 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.input.source

import com.fasterxml.jackson.annotation.JsonAutoDetect
import com.fasterxml.jackson.annotation.JsonProperty
import com.github.serivesmejia.eocvsim.input.InputSource
import com.github.serivesmejia.eocvsim.input.InputSourceInitializer
import com.github.serivesmejia.eocvsim.input.SourceColorFormat
import com.github.serivesmejia.eocvsim.util.InputFileFilter
import com.github.serivesmejia.eocvsim.config.ConfigManager
import org.deltacv.common.util.loggerForThis
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.wpilib.vision.camera.CvSink
import org.wpilib.vision.camera.HttpCamera

@JsonAutoDetect(
    fieldVisibility = JsonAutoDetect.Visibility.NONE,
    getterVisibility = JsonAutoDetect.Visibility.NONE,
    isGetterVisibility = JsonAutoDetect.Visibility.NONE,
    setterVisibility = JsonAutoDetect.Visibility.NONE,
    creatorVisibility = JsonAutoDetect.Visibility.NONE
)
class HttpSource @JvmOverloads constructor (
    @field:JsonProperty @JvmField var url: String = ""
) : InputSource(), KoinComponent {

    override val hasSlowInitialization: Boolean get() = true

    @Transient private var camera: HttpCamera? = null

    @Transient private var cvSink: CvSink? = null

    @Transient private var grabFrame = Mat()
    @Transient private var frontFrame = Mat()
    @Transient private var outFrame = Mat()
    @Transient private val frameLock = Any()
    @Transient @Volatile private var frameReady = false
    @Transient @Volatile private var stopCapture = false
    @Transient private var captureThread: Thread? = null
    @Transient private var initialized = false
    @Transient @Volatile private var capTimeNanos: Long = 0
    private val configManager: ConfigManager by inject()
    private val logger by loggerForThis()

    override val outputFormat: SourceColorFormat
        get() = SourceColorFormat.BGR

    override val hasNewFrame: Boolean
        get() = !isPaused && frameReady

    override fun init(): Boolean {
        if (initialized) return false

        if (!openStreamAndSink()) {
            return false
        }

        logger.info("HttpSource initialized")
        initialized = true
        frameReady = true
        capTimeNanos = System.nanoTime()
        startCaptureThread()
        return true
    }

    private fun openStreamAndSink(): Boolean {
        val openedCamera = try {
            HttpCamera("eocvsim_http_source", url)
        } catch (e: Exception) {
            logger.error("Error while initializing HTTP camera", e)
            return false
        }
        camera = openedCamera

        val sink = try {
            CvSink("eocvsim_http_sink").also {
                it.source = openedCamera
            }
        } catch (e: Exception) {
            logger.error("Error while setting up HTTP camera sink", e)
            closeStreamAndSink()
            return false
        }
        cvSink = sink

        val ok = try {
            sink.grabFrame(frontFrame, configManager.config.webcamOpenTimeoutSec)
        } catch (e: Exception) {
            logger.error("Error grabbing initial frame from HTTP camera", e)
            0L
        }
        if (ok == 0L || frontFrame.empty()) {
            logger.error("Failed to grab frame from HTTP camera: ${sink.error}")
            closeStreamAndSink()
            return false
        }

        return true
    }

    private fun closeStreamAndSink() {
        runCatching { cvSink?.close() }
        cvSink = null
        runCatching { camera?.close() }
        camera = null
    }

    private fun startCaptureThread() {
        stopCapture = false
        captureThread = Thread({
            var consecutiveFailures = 0
            var reconnectAttempts = 0

            while (!stopCapture && initialized) {
                val sink = cvSink
                if (sink == null) {
                    if (!attemptReconnect(++reconnectAttempts)) break
                    consecutiveFailures = 0
                    reconnectAttempts = 0
                    continue
                }

                val ok = try {
                    sink.grabFrame(grabFrame, configManager.config.webcamNewFrameTimeoutSec)
                } catch (e: Exception) {
                    if (stopCapture || !initialized) break
                    logger.warn("Error grabbing HTTP stream frame", e)
                    0L
                }
                if (stopCapture || !initialized) break

                if (isPaused) {
                    consecutiveFailures = 0
                    continue
                }

                if (ok != 0L && !grabFrame.empty()) {
                    consecutiveFailures = 0
                    reconnectAttempts = 0
                    synchronized(frameLock) {
                        val tmp = frontFrame
                        frontFrame = grabFrame
                        grabFrame = tmp
                        capTimeNanos = System.nanoTime()
                        frameReady = true
                    }
                } else {
                    consecutiveFailures++
                    if (consecutiveFailures >= 3) {
                        logger.warn("HttpSource stream stalled or disconnected ({}), attempting recovery...", url)
                        closeStreamAndSink()
                        if (attemptReconnect(++reconnectAttempts)) {
                            consecutiveFailures = 0
                            reconnectAttempts = 0
                        }
                    }
                }
            }
        }, "HttpSource-Capture").apply {
            isDaemon = true
            start()
        }
    }

    private fun attemptReconnect(attempt: Int): Boolean {
        val backoffMs = (1000L * attempt.coerceAtMost(3))
        try {
            Thread.sleep(backoffMs)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return false
        }
        if (stopCapture || !initialized) return false

        val ok = synchronized(frameLock) {
            if (openStreamAndSink()) {
                capTimeNanos = System.nanoTime()
                frameReady = true
                true
            } else {
                false
            }
        }
        if (ok) {
            logger.info("HttpSource recovered: {}", url)
        }
        return ok
    }

    override fun update(): Mat? {
        if (!initialized || isPaused) return null

        synchronized(frameLock) {
            if (!frameReady) return null
            val tmp = outFrame
            outFrame = frontFrame
            frontFrame = tmp
            frameReady = false
            return outFrame
        }
    }

    override fun reset() {
        if (!initialized) return
        teardown()
        synchronized(frameLock) {
            grabFrame.release()
            frontFrame.release()
            outFrame.release()
            frameReady = false
        }
        initialized = false
    }

    override fun close() = teardown()

    override fun onPause() {}

    override fun onResume() {}

    private fun teardown() {
        stopCapture = true
        val thread = captureThread
        captureThread = null
        thread?.interrupt()
        synchronized(frameLock) {
            closeStreamAndSink()
        }
        if (thread != null && thread !== Thread.currentThread()) {
            try {
                thread.join(2000)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    override fun internalCloneSource(): InputSource = HttpSource(url)

    override val sourceSize: Size
        get() = cvSink?.directMat?.size() ?: Size()

    override val fileFilters: InputFileFilter? get() = null
    override val captureTimeNanos: Long get() = capTimeNanos

    override fun toString(): String {
        return "HttpSource($url)"
    }
}

