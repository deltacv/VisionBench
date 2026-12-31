/*
 * Copyright (c) 2021 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.input.source

import com.fasterxml.jackson.annotation.JsonAutoDetect
import com.fasterxml.jackson.annotation.JsonProperty
import com.github.serivesmejia.eocvsim.input.InputSource
import com.github.serivesmejia.eocvsim.input.SourceColorFormat
import com.github.serivesmejia.eocvsim.util.InputFileFilter
import com.github.serivesmejia.eocvsim.util.InputFileFilters
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.videoio.VideoCapture
import org.opencv.videoio.Videoio
import org.openftc.easyopencv.MatRecycler
import org.slf4j.LoggerFactory

@JsonAutoDetect(
    fieldVisibility = JsonAutoDetect.Visibility.NONE,
    getterVisibility = JsonAutoDetect.Visibility.NONE,
    isGetterVisibility = JsonAutoDetect.Visibility.NONE,
    setterVisibility = JsonAutoDetect.Visibility.NONE,
    creatorVisibility = JsonAutoDetect.Visibility.NONE
)
class VideoSource @JvmOverloads constructor(
    @field:JsonProperty @JvmField var videoPath: String = "",
    @field:JsonProperty @JvmField var size: Size = Size()
) : InputSource() {

    override val hasSlowInitialization: Boolean get() = true

    @Transient private var video: VideoCapture? = null
    @Transient private var capTimeNanos: Long = 0
    @Transient private var lastFrame: MatRecycler.RecyclableMat? = null

    @Transient private var initialized = false

    @Transient private var matRecycler: MatRecycler? = null

    @Transient private var videoFps = 30.0
    @Transient private var nextFrameTimeNanos = 0L

    @Transient private val logger = LoggerFactory.getLogger(javaClass)

    override val sourceSize get() = size
    override val outputFormat: SourceColorFormat get() = SourceColorFormat.BGR
    override val hasNewFrame: Boolean
        get() = !isPaused && initialized && (lastFrame == null || System.nanoTime() >= nextFrameTimeNanos)

    override fun init(): Boolean {
        if (initialized) return false

        video = VideoCapture()
        video!!.open(videoPath)

        if (!video!!.isOpened) {
            logger.error("Unable to open video $videoPath")
            video = null
            return false
        }

        if (matRecycler == null) matRecycler = MatRecycler(4)

        val newFrame = matRecycler!!.takeMatOrNull()
        newFrame!!.release()

        video!!.read(newFrame)

        if (newFrame.empty()) {
            logger.error("Unable to open video $videoPath, returned Mat was empty.")
            newFrame.returnMat()
            video?.release()
            video = null
            return false
        }

        val fps = video!!.get(Videoio.CAP_PROP_FPS)
        videoFps = if (fps > 0.0) fps else 30.0
        nextFrameTimeNanos = 0L

        newFrame.release()
        matRecycler!!.returnMat(newFrame)

        initialized = true
        return true
    }

    override fun reset() {
        if (!initialized) return

        if (video?.isOpened == true) video!!.release()

        if (lastFrame?.isCheckedOut == true) lastFrame!!.returnMat()
        lastFrame = null

        matRecycler?.releaseAll()

        video = null
        nextFrameTimeNanos = 0L
        initialized = false
    }

    override fun close() {
        if (video?.isOpened == true) video!!.release()
        if (lastFrame?.isCheckedOut == true) lastFrame!!.returnMat()
        lastFrame = null
        matRecycler?.releaseAll()
    }

    override fun update(): Mat? {
        if (isPaused) return null

        val now = System.nanoTime()
        val periodNanos = (1_000_000_000.0 / videoFps).toLong()
        if (lastFrame != null && now < nextFrameTimeNanos) {
            return null
        }

        nextFrameTimeNanos = if (nextFrameTimeNanos == 0L || now - nextFrameTimeNanos > periodNanos) {
            now + periodNanos
        } else {
            nextFrameTimeNanos + periodNanos
        }

        if (lastFrame == null) lastFrame = matRecycler?.takeMatOrNull()
        val dst = lastFrame ?: return null
        if (video == null) return null

        val newFrame = matRecycler?.takeMatOrNull() ?: return null

        video!!.read(newFrame)
        capTimeNanos = now

        if (newFrame.empty()) {
            newFrame.returnMat()

            reset()
            init()
            return update()
        }

        if (sourceSize.area() == 0.0) size = newFrame.size()

        val targetW = sourceSize.width.toInt()
        val targetH = sourceSize.height.toInt()
        if (targetW > 0 && targetH > 0 && (newFrame.width() != targetW || newFrame.height() != targetH)) {
            Imgproc.resize(newFrame, dst, sourceSize, 0.0, 0.0, Imgproc.INTER_AREA)
            matRecycler?.returnMat(newFrame)
        } else {
            newFrame.copyTo(dst)
            matRecycler?.returnMat(newFrame)
        }

        return dst
    }

    override fun onPause() {}

    override fun onResume() {
        nextFrameTimeNanos = 0L
    }

    override fun internalCloneSource(): InputSource = VideoSource(videoPath, sourceSize)

    override val fileFilters: InputFileFilter get() = InputFileFilters.videoMediaFilter
    override val captureTimeNanos: Long get() = capTimeNanos

    override fun toString() = "VideoSource($videoPath, $sourceSize)"
}

