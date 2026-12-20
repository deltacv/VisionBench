/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.openftc.easyopencv

import android.graphics.Canvas
import org.deltacv.visionbench.pipeline.VisionBenchPipeline
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import java.util.concurrent.ConcurrentHashMap

/**
 * Adapts a legacy EasyOpenCV [OpenCvPipeline] (RGBA) to run inside the native BGR [VisionBenchPipeline] engine.
 */
class OpenCvPipelineWrapper(
    val pipeline: OpenCvPipeline
) : VisionBenchPipeline() {

    private var rgbaScratch: Mat? = null

    private val hasOverriddenOnDrawFrame: Boolean = onDrawFrameOverrideCache.computeIfAbsent(pipeline.javaClass) { clazz ->
        runCatching {
            val method = clazz.getMethod(
                "onDrawFrame",
                Canvas::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
                Any::class.java
            )
            method.declaringClass != OpenCvPipeline::class.java
        }.getOrDefault(true)
    }

    override fun processInternal(input: Mat, ctx: org.deltacv.visionbench.pipeline.FrameContext): Mat? {
        return process(input, ctx)
    }

    override fun process(input: Mat, ctx: org.deltacv.visionbench.pipeline.FrameContext): Mat? {
        val rgbaInput = if (input.channels() == 3) {
            val scratch = rgbaScratch ?: Mat().also { rgbaScratch = it }
            Imgproc.cvtColor(input, scratch, Imgproc.COLOR_BGR2RGBA)
            scratch
        } else {
            input
        }

        if (pipeline is TimestampedOpenCvPipeline) {
            pipeline.setTimestamp(ctx.captureTimeNanos)
        }

        val result: Mat? = OpenCvPipelineBridge.processFrameInternal(pipeline, rgbaInput)

        val hookCtx = pipeline.userContextForDrawHook
        if (hookCtx != null || hasOverriddenOnDrawFrame) {
            ctx.overlay { drawCtx ->
                val legacyCanvas = Canvas(drawCtx.canvas, drawCtx.width, drawCtx.height)
                pipeline.onDrawFrame(
                    legacyCanvas,
                    drawCtx.width,
                    drawCtx.height,
                    drawCtx.scale,
                    drawCtx.density,
                    hookCtx
                )
            }
        }

        return result
    }

    fun release() {
        rgbaScratch?.release()
        rgbaScratch = null
    }

    companion object {
        private val onDrawFrameOverrideCache = ConcurrentHashMap<Class<*>, Boolean>()
    }
}
