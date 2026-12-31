/*
 * Copyright (c) 2023 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.vision.external.gui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import org.deltacv.common.image.MatPoster
import org.firstinspires.ftc.robotcore.internal.collections.EvictingBlockingQueue
import org.jetbrains.skia.Color
import org.jetbrains.skiko.SkiaLayer
import org.jetbrains.skiko.SkiaLayerRenderDelegate
import org.jetbrains.skiko.SkikoRenderDelegate
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.core.Size
import org.openftc.easyopencv.MatRecycler
import org.openftc.easyopencv.OpenCvCamera.ViewportRenderingPolicy
import org.openftc.easyopencv.OpenCvViewRenderer
import org.openftc.easyopencv.OpenCvViewport
import org.openftc.easyopencv.OpenCvViewport.OptimizedRotation
import org.openftc.easyopencv.OpenCvViewport.RenderHook
import org.slf4j.LoggerFactory
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import javax.swing.JComponent
import javax.swing.SwingUtilities

class SwingOpenCvViewport(
    private val size: Size,
    fpsMeterDescriptor: String = "deltacv Vision"
) : OpenCvViewport, MatPoster {

    private val syncObj = Any()

    @Volatile
    private var userRequestedActive = false

    @Volatile
    private var userRequestedPause = false
    private val needToDeactivateRegardlessOfUser = false
    private var surfaceExistsAndIsReady = false

    private var isInitialized = false

    var dark = false

    private enum class RenderingState {
        STOPPED,
        ACTIVE,
        PAUSED
    }

    private val visionPreviewFrameQueue =
        EvictingBlockingQueue(ArrayBlockingQueue<MatRecycler.RecyclableMat>(VISION_PREVIEW_FRAME_QUEUE_CAPACITY + 1))
    private var framebufferRecycler: MatRecycler? = null

    @Volatile
    private var internalRenderingState = RenderingState.STOPPED
    val renderer: OpenCvViewRenderer = OpenCvViewRenderer(false, fpsMeterDescriptor)

    private val outputPosters = mutableListOf<MatPoster>()

    private val skiaLayer = SkiaLayer()
    val component: JComponent get() = skiaLayer

    var logger = LoggerFactory.getLogger(javaClass)

    private var renderHook: RenderHook? = null

    fun init() {
        if(isInitialized) {
            logger.warn("init() called on SwingOpenCvViewport, but it was already initialized! Ignoring redundant call.")
            return
        }

        visionPreviewFrameQueue.setEvictAction { value: MatRecycler.RecyclableMat? ->
            /*
             * If a Mat is evicted from the queue, we need
             * to make sure to return it to the Mat recycler
             */
            framebufferRecycler!!.returnMat(value)
        }

        skiaLayer.renderDelegate = SkiaLayerRenderDelegate(skiaLayer, object : SkikoRenderDelegate {
            override fun onRender(canvas: org.jetbrains.skia.Canvas, width: Int, height: Int, nanoTime: Long) {
                renderCanvas(Canvas(canvas, width, height))

                if (outputPosters.isNotEmpty()) {
                    synchronized(outputPosters) {
                        skiaLayer.screenshot().use { bmp ->
                            framebufferRecycler?.takeMatOrNull().let { mat ->
                                Utils.bitmapToMat(Bitmap(bmp), mat)

                                outputPosters.forEach { poster ->
                                    poster.post(mat)
                                }

                                framebufferRecycler?.returnMat(mat)
                            }
                        }
                    }
                }
            }
        })


        isInitialized = true

        setSize(size.width.toInt(), size.height.toInt())
    }

    var shouldPaintOrange = true

    fun attachTo(component: Any) {
        skiaLayer.attachTo(component)

        SwingUtilities.invokeLater {
            skiaLayer.needRedraw()
        }
    }

    fun attachOutputPoster(poster: MatPoster) {
        synchronized(outputPosters) {
            outputPosters.add(poster)
        }
    }

    fun detachOutputPoster(poster: MatPoster) {
        synchronized(outputPosters) {
            outputPosters.remove(poster)
        }
    }

    fun skiaPanel() = SkiaPanel(skiaLayer)

    override fun setSize(width: Int, height: Int) {
        synchronized(syncObj) {
            check(internalRenderingState == RenderingState.STOPPED) { "Cannot set size while renderer is active!" }

            //Make sure we don't have any mats hanging around
            //from when we might have been running before
            visionPreviewFrameQueue.clear()
            framebufferRecycler = MatRecycler(FRAMEBUFFER_RECYCLER_CAPACITY)

            SwingUtilities.invokeLater {
                skiaLayer.setSize(width, height)
                skiaLayer.repaint()
            }

            surfaceExistsAndIsReady = true
            checkState()
        }
    }

    override fun setFpsMeterEnabled(enabled: Boolean) {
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

    /***
     * Activate the render thread
     */
    @Synchronized
    override fun activate() {
        synchronized(syncObj) {
            userRequestedActive = true
            checkState()
        }
    }

    /***
     * Deactivate the render thread
     */
    override fun deactivate() {
        synchronized(syncObj) {
            userRequestedActive = false
            checkState()
        }
    }

    fun dispose() {
        deactivate()
        skiaLayer.dispose()
    }

    override fun setOptimizedViewRotation(rotation: OptimizedRotation) {}
    override fun notifyStatistics(fps: Float, pipelineMs: Int, overheadMs: Int) {
        renderer.notifyStatistics(fps, pipelineMs, overheadMs)
    }

    override fun setRecording(recording: Boolean) {}

    override fun post(mat: Mat, userContext: Any) {
        synchronized(syncObj) {
            //Are we actually rendering to the display right now? If not,
            //no need to waste time doing a memcpy
            if (internalRenderingState == RenderingState.ACTIVE) {
                /*
                 * We need to copy this mat before adding it to the queue,
                 * because the pointer that was passed in here is only known
                 * to be pointing to a certain frame while we're executing.
                 */

                /*
                 * Grab a framebuffer Mat from the recycler
                 * instead of doing a new alloc and then having
                 * to free it after rendering/eviction from queue
                 */
                val matToCopyTo = framebufferRecycler!!.takeMatOrInterrupt()

                mat.copyTo(matToCopyTo)
                matToCopyTo.context = userContext

                visionPreviewFrameQueue.offer(matToCopyTo)
            }
        }
    }

    /*
     * Called with syncObj held
     */
    fun checkState() {
        if(!isInitialized) {
            throw IllegalStateException("checkState() called before SwingOpenCvViewport was initialized! Call init() first.")
        }

        /*
         * If the surface isn't ready, don't do anything
         */
        if (!surfaceExistsAndIsReady) {
            logger.info("CheckState(): surface not ready or doesn't exist")
            return
        }

        /*
         * Does the user want us to stop?
         */if (!userRequestedActive || needToDeactivateRegardlessOfUser) {
            if (needToDeactivateRegardlessOfUser) {
                logger.info("CheckState(): lifecycle mandates deactivation regardless of user")
            } else {
                logger.info("CheckState(): user requested that we deactivate")
            }

            /*
             * We only need to stop the render thread if it's not
             * already stopped
             */if (internalRenderingState != RenderingState.STOPPED) {
                logger.info("CheckState(): deactivating viewport")

                /*
                 * Wait for him to die non-interuptibly
                 */
                internalRenderingState = RenderingState.STOPPED
            } else {
                logger.info("CheckState(): already deactivated")
            }
        } else if (userRequestedActive) {
            logger.info("CheckState(): user requested that we activate")

            /*
             * We only need to start the render thread if it's
             * stopped.
             */
            if (internalRenderingState == RenderingState.STOPPED) {
                logger.info("CheckState(): activating viewport")
                internalRenderingState = RenderingState.PAUSED
                internalRenderingState = if (userRequestedPause) {
                    RenderingState.PAUSED
                } else {
                    RenderingState.ACTIVE
                }
            } else {
                logger.info("CheckState(): already activated")
            }
        }
        if (internalRenderingState != RenderingState.STOPPED) {
            if (userRequestedPause && internalRenderingState != RenderingState.PAUSED
                || !userRequestedPause && internalRenderingState != RenderingState.ACTIVE
            ) {
                internalRenderingState = if (userRequestedPause) {
                    logger.info("CheckState(): pausing viewport")
                    RenderingState.PAUSED
                } else {
                    logger.info("CheckState(): resuming viewport")
                    RenderingState.ACTIVE
                }

                /*
                 * Interrupt him so that he's not stuck looking at his frame queue.
                 * (We stop filling the frame queue if the user requested pause so
                 * we aren't doing pointless memcpys)
                 */
            }
        }
    }

    private val canvasLock = Any()
    private lateinit var lastFrame: MatRecycler.RecyclableMat

    private fun renderCanvas(canvas: Canvas) {
        if (!::lastFrame.isInitialized) {
            lastFrame = framebufferRecycler!!.takeMatOrNull()
        }

        synchronized(canvasLock) {
            if (dark) {
                canvas.drawColor(Color.BLACK)
            } else {
                canvas.drawColor(Color.WHITE)
            }

            when (internalRenderingState) {
                RenderingState.ACTIVE -> {
                    shouldPaintOrange = true

                    val mat: MatRecycler.RecyclableMat = try {
                        //Grab a Mat from the frame queue
                        val frame = visionPreviewFrameQueue.poll(10, TimeUnit.MILLISECONDS) ?: lastFrame

                        frame
                    } catch (_: InterruptedException) {

                        //Note: we actually don't re-interrupt ourselves here, because interrupts are also
                        //used to simply make sure we properly pick up a transition to the PAUSED state, not
                        //just when we're trying to close. If we're trying to close, then exitRequested will
                        //be set, and since we break immediately right here, the close will be handled cleanly.
                        //Thread.currentThread().interrupt();
                        return
                    }

                    mat.copyTo(lastFrame)

                    if (mat.empty()) {
                        return // nope out
                    }

                    /*
                    * For some reason, the canvas will very occasionally be null upon closing.
                    * Stack Overflow seems to suggest this means the canvas has been destroyed.
                    * However, surfaceDestroyed(), which is called right before the surface is
                    * destroyed, calls checkState(), which *SHOULD* block until we die. This
                    * works most of the time, but not always? We don't yet understand...
                    */
                    renderer.render(mat, canvas, renderHook, mat.context)

                    //We're done with that Mat object; return it to the Mat recycler so it can be used again later
                    if (mat !== lastFrame) {
                        framebufferRecycler!!.returnMat(mat)
                    }
                }

                RenderingState.PAUSED -> {
                    if (shouldPaintOrange) {
                        shouldPaintOrange = false
                        renderer.renderPaused(canvas)
                    }
                }

                else -> {
                    drawNoActiveView(canvas)
                }
            }
        }
    }

    private fun drawNoActiveView(canvas: Canvas) {
        val backgroundColor = if (dark) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        val textColor = if (dark) android.graphics.Color.WHITE else android.graphics.Color.BLACK

        canvas.drawColor(backgroundColor)

        val paint = Paint().apply {
            color = textColor
            textSize = 40f
            isAntiAlias = true
            typeface = Typeface.DEFAULT_BOLD
        }

        val message = "No Active View"
        val textWidth = paint.measureText(message)
        val x = (canvas.width - textWidth) / 2f
        val y = canvas.height / 2f

        canvas.drawText(message, x, y, paint)
    }

    fun clearViewport() {
        visionPreviewFrameQueue.clear()

        synchronized(canvasLock) {
            if (::lastFrame.isInitialized) {
                lastFrame.release()
            }
        }
    }

    override fun setRenderingPolicy(policy: ViewportRenderingPolicy) {}
    override fun setRenderHook(renderHook: RenderHook) {
        logger.debug("setRenderHook(): ${renderHook::class.simpleName}")
        this.renderHook = renderHook
    }

    fun pollLastFrame(dst: Mat) {
        synchronized(canvasLock) {
            if (::lastFrame.isInitialized && !lastFrame.empty()) {
                lastFrame.copyTo(dst)
            }
        }
    }

    companion object {
        private const val VISION_PREVIEW_FRAME_QUEUE_CAPACITY = 2

        //So that the evicting queue can be full, and the render thread has one checked out (+1) and post() can still take one (+1).
        private const val FRAMEBUFFER_RECYCLER_CAPACITY = VISION_PREVIEW_FRAME_QUEUE_CAPACITY + 4
    }
}
