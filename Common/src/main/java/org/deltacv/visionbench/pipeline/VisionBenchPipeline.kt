/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.visionbench.pipeline

import android.graphics.Typeface
import org.opencv.core.Mat

/**
 * First-class VisionBench pipeline base class operating natively in BGR (`CV_8UC3`).
 */
abstract class VisionBenchPipeline {
    private var isFirstFrame = true

    open fun init(firstFrame: Mat) {}

    /**
     * Processes a BGR (`CV_8UC3`) frame and returns the output [Mat] (BGR or RGBA), or `null` to skip posting.
     */
    abstract fun process(input: Mat, ctx: FrameContext): Mat?

    open fun processInternal(input: Mat, ctx: FrameContext): Mat? {
        if (isFirstFrame) {
            init(input)
            isFirstFrame = false
        }
        return process(input, ctx)
    }

    object Typefaces {
        @JvmField val DEFAULT = Typeface.DEFAULT.theTypeface
        @JvmField val DEFAULT_BOLD = Typeface.DEFAULT_BOLD.theTypeface
        @JvmField val DEFAULT_ITALIC = Typeface.DEFAULT_ITALIC.theTypeface
    }
}
