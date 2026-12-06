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
 * streaming processed frames (including offscreen Skiko overlays) over HTTP MJPEG.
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

    private val bgrMat = Mat()

    init {
        logger.info("MJPEG stream started on port {} (source={})", port, sourceName)
    }

    override fun post(mat: Mat, userContext: Any) {
        if (mat.empty()) return

        when (mat.channels()) {
            4 -> {
                Imgproc.cvtColor(mat, bgrMat, Imgproc.COLOR_RGBA2BGR)
                cvSource.putFrame(bgrMat)
            }
            3 -> cvSource.putFrame(mat)
            else -> {
                Imgproc.cvtColor(mat, bgrMat, Imgproc.COLOR_GRAY2BGR)
                cvSource.putFrame(bgrMat)
            }
        }
    }

    override fun close() {
        runCatching { mjpegServer.close() }
        runCatching { cvSource.close() }
        bgrMat.release()
    }
}
