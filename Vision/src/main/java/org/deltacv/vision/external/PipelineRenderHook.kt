/*
 * Copyright (c) 2023 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.vision.external

import android.graphics.Canvas
import org.deltacv.visionbench.pipeline.DrawContext
import org.openftc.easyopencv.OpenCvViewport
import org.openftc.easyopencv.OpenCvViewport.RenderHook

object PipelineRenderHook : RenderHook {
    override fun onDrawFrame(canvas: Canvas, onscreenWidth: Int, onscreenHeight: Int, scaleBmpPxToCanvasPx: Float, canvasDensityScale: Float, userContext: Any) {
        val frameContext = userContext as OpenCvViewport.FrameContext

        val actions = frameContext.overlayActions
        if (actions != null && actions.isNotEmpty()) {
            val drawCtx = DrawContext(
                canvas.theCanvas,
                onscreenWidth,
                onscreenHeight,
                scaleBmpPxToCanvasPx,
                canvasDensityScale
            )
            for (action in actions) {
                action.accept(drawCtx)
            }
            return
        }

        // Legacy OpenCvCameraBase path
        if (frameContext.generatingPipeline != null) {
            frameContext.generatingPipeline.onDrawFrame(canvas, onscreenWidth, onscreenHeight, scaleBmpPxToCanvasPx, canvasDensityScale, frameContext.userContext)
        }
    }
}

