/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.vision.external

import android.graphics.Canvas
import org.deltacv.common.image.MatPoster
import org.jetbrains.skia.Bitmap as SkiaBitmap
import org.jetbrains.skia.Color
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.openftc.easyopencv.MatRecycler
import org.openftc.easyopencv.OpenCvCamera.ViewportRenderingPolicy
import org.openftc.easyopencv.OpenCvViewRenderer
import org.openftc.easyopencv.OpenCvViewport
import org.openftc.easyopencv.OpenCvViewport.OptimizedRotation
import org.openftc.easyopencv.OpenCvViewport.RenderHook
import org.slf4j.LoggerFactory

/**
 * Headless [OpenCvViewport] backed by a CPU raster Skia [Surface] instead of Swing/AWT [SkiaLayer].
 * Renders OpenCV frames and [RenderHook] / Skiko overlays offscreen on demand only when at least one
 * [MatPoster] is attached, offloading Skia rasterization + readback to a single conflating worker thread
 * so the pipeline loop is never blocked.
 */
class OffscreenSkiaOpenCvViewport(
    private var size: Size,
    fpsMeterDescriptor: String = "deltacv Vision"
) : OpenCvViewport, MatPoster {

    private val syncObj = Any()
    private val logger = LoggerFactory.getLogger(javaClass)

    @Volatile
    private var userRequestedActive = false

    @Volatile
    private var userRequestedPause = false

    @Volatile
    private var isInitialized = false

    @Volatile
    private var internalRenderingState = RenderingState.STOPPED

    private enum class RenderingState {
        STOPPED,
        ACTIVE,
        PAUSED
    }

    @Volatile
    private var fpsMeterEnabled = false

    val renderer = OpenCvViewRenderer(false, fpsMeterDescriptor)

    @Volatile
    private var renderHook: RenderHook? = null
    private val outputPosters = mutableListOf<MatPoster>()

    private var surface: Surface? = null
    private var skiaBitmap: SkiaBitmap? = null
    private var skiaImageInfo: ImageInfo? = null
    private var outputRecycler: MatRecycler? = null

    // Conflating 1-frame async render queue so Skia never stalls the pipeline thread
    private val renderLock = Object()
    private var pendingInputMat: Mat? = null
    private var pendingUserContext: Any = Unit
    private var hasPendingFrame = false
    @Volatile
    private var workerRunning = false
    private var workerThread: Thread? = null

    var dark: Boolean = false

    fun init() {
        if (isInitialized) return
        isInitialized = true
        setSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1))
        startWorker()
    }

    private fun startWorker() {
        if (workerRunning) return
        workerRunning = true
        workerThread = Thread({
            val localMat = Mat()
            while (workerRunning) {
                var ctx: Any = Unit
                var gotFrame = false
                synchronized(renderLock) {
                    while (workerRunning && !hasPendingFrame) {
                        try {
                            renderLock.wait(200)
                        } catch (_: InterruptedException) {
                            if (!workerRunning) break
                        }
                    }
                    if (workerRunning && hasPendingFrame) {
                        pendingInputMat?.copyTo(localMat)
                        ctx = pendingUserContext
                        hasPendingFrame = false
                        gotFrame = true
                    }
                }
                if (gotFrame && !localMat.empty()) {
                    renderAndDispatch(localMat, ctx)
                }
            }
            localMat.release()
        }, "OffscreenSkiaViewport-Worker").apply {
            isDaemon = true
            start()
        }
    }

    fun attachOutputPoster(poster: MatPoster) {
        synchronized(outputPosters) {
            if (!outputPosters.contains(poster)) {
                outputPosters.add(poster)
            }
        }
    }

    fun detachOutputPoster(poster: MatPoster) {
        synchronized(outputPosters) {
            outputPosters.remove(poster)
        }
    }

    override fun setSize(width: Int, height: Int) {
        synchronized(syncObj) {
            val safeW = width.coerceAtLeast(1)
            val safeH = height.coerceAtLeast(1)
            if (isInitialized && surface != null && safeW == size.width.toInt() && safeH == size.height.toInt()) {
                return
            }

            size = Size(safeW.toDouble(), safeH.toDouble())

            surface?.close()
            skiaBitmap?.close()

            val info = ImageInfo(safeW, safeH, ColorType.RGBA_8888, ColorAlphaType.PREMUL)
            surface = Surface.makeRaster(info)
            skiaBitmap = SkiaBitmap().apply { allocPixels(info) }
            skiaImageInfo = info
            if (outputRecycler == null) {
                outputRecycler = MatRecycler(4)
            }
            checkState()
        }
    }

    override fun setFpsMeterEnabled(enabled: Boolean) {
        fpsMeterEnabled = enabled
        renderer.setFpsMeterEnabled(enabled)
    }

    override fun resume() {
        synchronized(syncObj) {
            userRequestedPause = false
            checkState()
        }
    }

    override fun pause() {
        synchronized(syncObj) {
            userRequestedPause = true
            checkState()
        }
    }

    override fun activate() {
        synchronized(syncObj) {
            userRequestedActive = true
            checkState()
        }
    }

    override fun deactivate() {
        synchronized(syncObj) {
            userRequestedActive = false
            checkState()
        }
    }

    fun dispose() {
        deactivate()
        workerRunning = false
        synchronized(renderLock) {
            renderLock.notifyAll()
        }
        val thread = workerThread
        workerThread = null
        thread?.interrupt()
        if (thread != null && thread !== Thread.currentThread()) {
            runCatching { thread.join(2000) }
        }
        synchronized(renderLock) {
            pendingInputMat?.release()
            pendingInputMat = null
        }

        synchronized(syncObj) {
            surface?.close()
            skiaBitmap?.close()
            outputRecycler?.releaseAll()
            outputRecycler = null
            surface = null
            skiaBitmap = null
            skiaImageInfo = null
        }
    }

    override fun setOptimizedViewRotation(rotation: OptimizedRotation) {}

    override fun notifyStatistics(fps: Float, pipelineMs: Int, overheadMs: Int) {
        renderer.notifyStatistics(fps, pipelineMs, overheadMs)
    }

    override fun setRecording(recording: Boolean) {}

    override fun setRenderingPolicy(policy: ViewportRenderingPolicy) {}

    override fun setRenderHook(renderHook: RenderHook) {
        logger.debug("setRenderHook(): {}", renderHook::class.simpleName)
        this.renderHook = renderHook
    }

    override fun post(mat: Mat, userContext: Any) {
        if (internalRenderingState != RenderingState.ACTIVE || mat.empty()) return
        val postersSnapshot: List<MatPoster>
        synchronized(outputPosters) {
            if (outputPosters.isEmpty()) return
            postersSnapshot = outputPosters.toList()
        }

        // Adaptive fast path: skip Skia rasterization & readback when no overlay/FPS meter needs rendering
        if (renderHook == null && !fpsMeterEnabled) {
            for (poster in postersSnapshot) {
                poster.post(mat, userContext)
            }
            return
        }

        synchronized(renderLock) {
            if (pendingInputMat == null) {
                pendingInputMat = Mat()
            }
            mat.copyTo(pendingInputMat)
            pendingUserContext = userContext
            hasPendingFrame = true
            renderLock.notifyAll()
        }
    }

    private fun renderAndDispatch(mat: Mat, userContext: Any) {
        val postersSnapshot: List<MatPoster>
        synchronized(outputPosters) {
            if (outputPosters.isEmpty()) return
            postersSnapshot = outputPosters.toList()
        }

        synchronized(syncObj) {
            if (internalRenderingState != RenderingState.ACTIVE || mat.empty()) return

            // Match surface size to the incoming frame to avoid upscaling to 1080x720 with white borders
            if (mat.width() != size.width.toInt() || mat.height() != size.height.toInt()) {
                setSize(mat.width(), mat.height())
            }

            val rasterSurface = surface ?: return
            val bmp = skiaBitmap ?: return
            val info = skiaImageInfo ?: return
            val recycler = outputRecycler ?: return

            val canvas = Canvas(rasterSurface.canvas, rasterSurface.width, rasterSurface.height)
            canvas.drawColor(if (dark) Color.BLACK else Color.WHITE)

            renderer.render(mat, canvas, renderHook, userContext)

            if (rasterSurface.readPixels(bmp, 0, 0)) {
                val read = bmp.readPixels(info, info.width * 4, 0, 0) ?: return
                val outMat = recycler.takeMatOrNull() ?: return
                try {
                    if (outMat.rows() != info.height || outMat.cols() != info.width || outMat.type() != CvType.CV_8UC4) {
                        outMat.create(info.height, info.width, CvType.CV_8UC4)
                    }
                    outMat.put(0, 0, read)
                    for (poster in postersSnapshot) {
                        poster.post(outMat, userContext)
                    }
                } finally {
                    recycler.returnMat(outMat)
                }
            }
        }
    }

    private fun checkState() {
        if (!isInitialized) return
        internalRenderingState = when {
            !userRequestedActive -> RenderingState.STOPPED
            userRequestedPause -> RenderingState.PAUSED
            else -> RenderingState.ACTIVE
        }
    }
}
