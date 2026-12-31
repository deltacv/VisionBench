/*
 * Copyright (c) 2026 Sebastian Erives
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
import org.wpilib.util.PixelFormat
import org.wpilib.vision.camera.CvSink
import org.wpilib.vision.camera.UsbCamera
import org.wpilib.vision.camera.VideoMode

@JsonAutoDetect(
    fieldVisibility = JsonAutoDetect.Visibility.NONE,
    getterVisibility = JsonAutoDetect.Visibility.NONE,
    isGetterVisibility = JsonAutoDetect.Visibility.NONE,
    setterVisibility = JsonAutoDetect.Visibility.NONE,
    creatorVisibility = JsonAutoDetect.Visibility.NONE
)
class CameraSource : InputSource, KoinComponent {

    companion object {
        @JvmStatic var currentWebcamIndex = -1
    }

    override val hasSlowInitialization = true

    @JsonProperty @JvmField var cameraPortIndex = -1
    @JsonProperty @JvmField var exactPortMatch = false
    @JsonProperty @JvmField var vendorId: Int? = null
    @JsonProperty @JvmField var productId: Int? = null
    @Transient var webcamName = ""

    @JsonProperty @JvmField var videoMode: VideoMode? = null

    @Transient var camera: UsbCamera? = null
        private set

    @Transient private var cvSink: CvSink? = null
    @Transient private var grabFrame = Mat()
    @Transient private var frontFrame = Mat()
    @Transient private var outFrame = Mat()
    @Transient private val frameLock = Any()
    @Transient @Volatile private var frameReady = false
    @Transient @Volatile private var stopCapture = false
    @Transient private var captureThread: Thread? = null
    @Transient private var initialized = false
    @Transient var isLegacyByIndex = false
    @Transient @Volatile private var capTimeNanos = 0L

    private val configManager: ConfigManager by inject()
    private val logger by loggerForThis()

    constructor() : super()

    constructor(webcamName: String?, videoMode: VideoMode?) : super() {
        this.webcamName = webcamName ?: ""
        this.videoMode = videoMode
    }

    constructor(webcamName: String?, vendorId: Int?, productId: Int?, videoMode: VideoMode?) : super() {
        this.webcamName = webcamName ?: ""
        this.vendorId = vendorId
        this.productId = productId
        this.videoMode = videoMode
    }

    constructor(
        webcamName: String?,
        cameraPortIndex: Int,
        exactPortMatch: Boolean,
        vendorId: Int?,
        productId: Int?,
        videoMode: VideoMode?
    ) : super() {
        this.webcamName = webcamName ?: ""
        this.cameraPortIndex = cameraPortIndex
        this.exactPortMatch = exactPortMatch
        this.vendorId = vendorId
        this.productId = productId
        this.videoMode = videoMode
    }

    constructor(cameraPortIndex: Int, videoMode: VideoMode?) : super() {
        this.cameraPortIndex = cameraPortIndex
        this.videoMode = videoMode
        this.isLegacyByIndex = true
    }

    override val sourceSize: Size
        get() = videoMode?.let { Size(it.width.toDouble(), it.height.toDouble()) } ?: Size()

    override val outputFormat: SourceColorFormat
        get() = SourceColorFormat.BGR

    override val hasNewFrame: Boolean
        get() = !isPaused && frameReady

    override fun init(): Boolean {
        if (initialized) return false

        if (!openCameraAndSink()) {
            return false
        }

        initialized = true
        frameReady = true
        capTimeNanos = System.nanoTime()
        currentWebcamIndex = cameraPortIndex
        startCaptureThread()
        return true
    }

    private fun openCameraAndSink(): Boolean {
        val cameras = try {
            UsbCamera.enumerateUsbCameras()
        } catch (e: Exception) {
            logger.warn("Error enumerating USB cameras", e)
            return false
        }

        val matchedInfo = when {
            exactPortMatch -> cameras.firstOrNull {
                cameraPortIndex >= 0 &&
                        it.dev == cameraPortIndex &&
                        vendorId != null && productId != null &&
                        it.vendorId == vendorId &&
                        it.productId == productId
            } ?: run {
                logger.error("Camera not found on the same connection: $cameraPortIndex")
                return false
            }

            cameraPortIndex >= 0 -> cameras.firstOrNull { it.dev == cameraPortIndex }
                ?: run {
                    logger.error("Camera not found on port: $cameraPortIndex")
                    return false
                }

            vendorId != null && productId != null -> cameras.firstOrNull {
                it.vendorId == vendorId && it.productId == productId
            } ?: run {
                logger.error("Camera not found by VID/PID: $vendorId:$productId")
                return false
            }

            webcamName.isNotEmpty() -> cameras.firstOrNull { it.name == webcamName }
                ?: run {
                    logger.error("Camera not found: $webcamName")
                    return false
                }

            else -> null
        }

        val openedCamera = try {
            if (matchedInfo != null) {
                webcamName = matchedInfo.name
                UsbCamera(matchedInfo.name, matchedInfo.dev)
            } else {
                UsbCamera("$cameraPortIndex", cameraPortIndex)
            }
        } catch (e: Exception) {
            logger.error("Failed to create UsbCamera for port $cameraPortIndex", e)
            return false
        }

        camera = openedCamera
        openedCamera.videoMode = videoMode ?: openedCamera.videoMode

        logger.info("Camera started: ${matchedInfo?.name ?: webcamName.ifEmpty { "Camera $cameraPortIndex" }} ${openedCamera.videoMode?.stringify()}")

        val sink = try {
            CvSink("eocvsim_sink_$cameraPortIndex", PixelFormat.BGR).also {
                it.source = openedCamera
            }
        } catch (e: Exception) {
            logger.error("Failed to create CvSink for camera $cameraPortIndex", e)
            closeCameraAndSink()
            return false
        }
        cvSink = sink

        val grabOk = try {
            sink.grabFrame(frontFrame, configManager.config.webcamOpenTimeoutSec) != 0L && !frontFrame.empty()
        } catch (e: Exception) {
            logger.error("Error grabbing initial camera frame", e)
            false
        }

        if (!grabOk) {
            logger.error("Failed to open camera: ${sink.error}")
            closeCameraAndSink()
            return false
        }

        return true
    }

    private fun closeCameraAndSink() {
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

                val ts = try {
                    sink.grabFrame(grabFrame, configManager.config.webcamNewFrameTimeoutSec)
                } catch (e: Exception) {
                    if (stopCapture || !initialized) break
                    logger.warn("Error grabbing camera frame", e)
                    0L
                }
                if (stopCapture || !initialized) break

                if (isPaused) {
                    consecutiveFailures = 0
                    try {
                        Thread.sleep(50)
                    } catch (_: InterruptedException) {
                        break
                    }
                    continue
                }

                if (ts != 0L && !grabFrame.empty()) {
                    consecutiveFailures = 0
                    reconnectAttempts = 0
                    synchronized(frameLock) {
                        val tmp = frontFrame
                        frontFrame = grabFrame
                        grabFrame = tmp
                        capTimeNanos = ts
                        frameReady = true
                    }
                } else {
                    consecutiveFailures++
                    if (consecutiveFailures >= 3) {
                        logger.warn(
                            "Camera stream stalled or disconnected ({}), attempting recovery...",
                            webcamName.ifEmpty { "port $cameraPortIndex" }
                        )
                        closeCameraAndSink()
                        if (attemptReconnect(++reconnectAttempts)) {
                            consecutiveFailures = 0
                            reconnectAttempts = 0
                        }
                    }
                }
            }
        }, "CameraSource-Capture-$cameraPortIndex").apply {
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
            if (openCameraAndSink()) {
                capTimeNanos = System.nanoTime()
                frameReady = true
                true
            } else {
                false
            }
        }
        if (ok) {
            logger.info("Camera recovered: {}", webcamName.ifEmpty { "port $cameraPortIndex" })
        }
        return ok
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

    override fun update(): Mat? {
        if (isPaused) return null

        synchronized(frameLock) {
            if (!frameReady) return null
            val tmp = outFrame
            outFrame = frontFrame
            frontFrame = tmp
            frameReady = false
            return outFrame
        }
    }

    override fun onPause() {}

    override fun onResume() {}

    private fun teardown() {
        stopCapture = true
        val thread = captureThread
        captureThread = null
        thread?.interrupt()
        synchronized(frameLock) {
            closeCameraAndSink()
        }
        if (thread != null && thread !== Thread.currentThread()) {
            try {
                thread.join(2000)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        currentWebcamIndex = -1
    }

    override fun internalCloneSource(): InputSource =
        if (isLegacyByIndex) CameraSource(cameraPortIndex, videoMode)
        else CameraSource(webcamName, cameraPortIndex, exactPortMatch, vendorId, productId, videoMode)

    override val fileFilters: InputFileFilter? = null
    override val captureTimeNanos get() = capTimeNanos

    override fun toString() =
        "CameraSource($webcamName, port=$cameraPortIndex, exactPortMatch=$exactPortMatch, vid=$vendorId, pid=$productId, ${videoMode?.stringify()})"

    private fun VideoMode.stringify() = "${width}x${height}@${fps} $pixelFormat"
}