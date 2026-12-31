/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.server

import org.deltacv.common.image.MatPoster
import org.deltacv.common.util.loggerForThis
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import org.wpilib.util.PixelFormat
import org.wpilib.vision.camera.CvSource
import org.wpilib.vision.camera.MjpegServer

/**
 * [MatPoster] backed by WPILib cscore ([CvSource] + [MjpegServer]),
 * streaming processed frames over HTTP MJPEG on a conflating background worker thread
 * so JPEG encoding never stalls the pipeline loop.
 */
class ServerMatPoster(
    sourceName: String = "VisionBench",
    width: Int = 640,
    height: Int = 480,
    val port: Int = 1181
) : MatPoster, AutoCloseable {

    private val logger by loggerForThis()

    private val cvSource = CvSource(sourceName, PixelFormat.MJPEG, width, height, 30)
    private val mjpegServer = MjpegServer("serve_$sourceName", port).apply {
        setSource(cvSource)
        setCompression(75)
    }

    private val lock = Object()
    private val pendingMat = Mat()
    private val workMat = Mat()
    private val bgrMat = Mat()
    private var hasPending = false

    @Volatile
    private var running = true

    private val encoderThread = Thread({
        while (running) {
            var gotFrame = false
            synchronized(lock) {
                while (running && !hasPending) {
                    try {
                        lock.wait(200)
                    } catch (_: InterruptedException) {
                        if (!running) break
                    }
                }
                if (running && hasPending) {
                    pendingMat.copyTo(workMat)
                    hasPending = false
                    gotFrame = true
                }
            }

            if (gotFrame && !workMat.empty()) {
                try {
                    when (workMat.channels()) {
                        4 -> {
                            Imgproc.cvtColor(workMat, bgrMat, Imgproc.COLOR_RGBA2BGR)
                            cvSource.putFrame(bgrMat)
                        }
                        3 -> cvSource.putFrame(workMat)
                        else -> {
                            Imgproc.cvtColor(workMat, bgrMat, Imgproc.COLOR_GRAY2BGR)
                            cvSource.putFrame(bgrMat)
                        }
                    }
                } catch (t: Throwable) {
                    logger.warn("Failed to encode/push MJPEG frame", t)
                }
            }
        }
    }, "ServerMatPoster-Encoder").apply {
        isDaemon = true
        start()
    }

    init {
        logger.info("MJPEG stream started on port {} (source={})", port, sourceName)
    }

    override fun post(mat: Mat, userContext: Any) {
        if (!running || mat.empty()) return
        synchronized(lock) {
            mat.copyTo(pendingMat)
            hasPending = true
            lock.notifyAll()
        }
    }

    override fun close() {
        running = false
        synchronized(lock) {
            lock.notifyAll()
        }
        encoderThread.interrupt()
        runCatching { encoderThread.join(2000) }
        runCatching { mjpegServer.close() }
        runCatching { cvSource.close() }
        synchronized(lock) {
            pendingMat.release()
        }
        workMat.release()
        bgrMat.release()
    }
}
