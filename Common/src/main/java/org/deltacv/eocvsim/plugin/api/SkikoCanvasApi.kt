/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.eocvsim.plugin.api

import org.jetbrains.skia.Canvas

enum class SkikoCursor {
    DEFAULT,
    HAND,
    TEXT,
    CROSSHAIR,
    RESIZE_EW,
    RESIZE_NS,
    RESIZE_NWSE,
    RESIZE_NESW
}

interface SkikoCanvasHandle {
    fun requestRepaint()
    fun setCursor(cursor: SkikoCursor) {}
    fun close()
}

interface SkikoCanvasRenderer {
    fun onAttach(handle: SkikoCanvasHandle) {}
    fun onRender(canvas: Canvas, width: Int, height: Int, dpi: Float)
    fun onResize(width: Int, height: Int, dpi: Float) {}
    fun onPointerMove(x: Float, y: Float) {}
    fun onPointerButton(button: Int, pressed: Boolean, x: Float, y: Float) {}
    fun onWheel(deltaX: Float, deltaY: Float, x: Float, y: Float) {}
    fun onKey(keyCode: Int, pressed: Boolean, modifiers: Int) {}
    fun onTextInput(text: String) {}
    fun onFocusChanged(focused: Boolean) {}
    fun onDetach() {}
}
