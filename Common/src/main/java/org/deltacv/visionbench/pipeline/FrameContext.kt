/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.visionbench.pipeline

import org.deltacv.eocvsim.stream.ImageStreamer
import org.opencv.core.Mat
import java.util.function.Consumer

/**
 * Per-frame execution context passed to [VisionBenchPipeline.process].
 */
class FrameContext(
    val captureTimeNanos: Long,
    private val streamer: ImageStreamer? = null
) {
    var overlayActions: MutableList<Consumer<DrawContext>>? = null
        private set

    /**
     * Registers an overlay draw callback for this frame. Multiple calls per frame are executed in order.
     */
    fun overlay(block: Consumer<DrawContext>) {
        val list = overlayActions ?: ArrayList<Consumer<DrawContext>>(2).also { overlayActions = it }
        list.add(block)
    }

    /**
     * Streams an intermediate debug [Mat] to the configured [ImageStreamer], if available.
     */
    @JvmOverloads
    fun stream(id: Int, image: Mat, cvtCode: Int? = null) {
        streamer?.sendFrame(id, image, cvtCode)
    }
}
