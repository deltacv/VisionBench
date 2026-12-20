/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.visionbench.pipeline

import org.jetbrains.skia.Canvas

/**
 * Skia drawing context passed to [FrameContext.overlay] callbacks when the viewport renders a frame.
 */
class DrawContext(
    @JvmField val canvas: Canvas,
    @JvmField val width: Int,
    @JvmField val height: Int,
    @JvmField val scale: Float,
    @JvmField val density: Float
)
