/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui.component.visualizer

import org.deltacv.eocvsim.plugin.api.SkikoCanvasHandle
import org.deltacv.eocvsim.plugin.api.SkikoCanvasRenderer
import org.deltacv.eocvsim.plugin.api.SkikoCursor
import org.jetbrains.skia.Canvas
import org.jetbrains.skiko.SkiaLayer
import org.jetbrains.skiko.SkikoRenderDelegate
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Cursor
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseMotionAdapter
import java.awt.event.MouseWheelEvent
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JPanel
import javax.swing.SwingUtilities

/**
 * Swing [JPanel] backed by Skiko's [SkiaLayer] that hosts an agnostic [SkikoCanvasRenderer]
 * inside a [Visualizer] editor tab.
 */
class SkikoCanvasTabPanel(
    private val renderer: SkikoCanvasRenderer,
    private val onCloseRequested: () -> Unit = {}
) : JPanel(BorderLayout()), SkikoCanvasHandle {

    private val skiaLayer = SkiaLayer()
    private val redrawScheduled = AtomicBoolean(false)
    @Volatile
    private var disposed = false
    @Volatile
    private var lastLogicalWidth = -1
    @Volatile
    private var lastLogicalHeight = -1
    @Volatile
    private var lastDpi = -1f

    init {
        val bg = Color(0x14, 0x14, 0x17)
        background = bg
        border = null
        isOpaque = true
        isFocusable = true
        focusTraversalKeysEnabled = false

        skiaLayer.background = bg
        skiaLayer.isOpaque = true
        skiaLayer.isFocusable = true
        skiaLayer.focusTraversalKeysEnabled = false

        skiaLayer.renderDelegate = object : SkikoRenderDelegate {
            override fun onRender(canvas: Canvas, width: Int, height: Int, nanoTime: Long) {
                if (disposed) return
                val lw = skiaLayer.width
                val lh = skiaLayer.height
                val dpi = skiaLayer.contentScale
                if (lw > 0 && lh > 0 && (lw != lastLogicalWidth || lh != lastLogicalHeight || dpi != lastDpi)) {
                    lastLogicalWidth = lw
                    lastLogicalHeight = lh
                    lastDpi = dpi
                    renderer.onResize(lw, lh, dpi)
                }
                renderer.onRender(canvas, width, height, dpi)
            }
        }

        skiaLayer.addComponentListener(object : ComponentAdapter() {
            override fun componentResized(e: ComponentEvent) {
                if (disposed) return
                val lw = skiaLayer.width.coerceAtLeast(1)
                val lh = skiaLayer.height.coerceAtLeast(1)
                val dpi = skiaLayer.contentScale
                lastLogicalWidth = lw
                lastLogicalHeight = lh
                lastDpi = dpi
                renderer.onResize(lw, lh, dpi)
                requestRepaint()
            }

            override fun componentShown(e: ComponentEvent) {
                if (disposed || skiaLayer.width <= 0 || skiaLayer.height <= 0) return
                val lw = skiaLayer.width
                val lh = skiaLayer.height
                val dpi = skiaLayer.contentScale
                lastLogicalWidth = lw
                lastLogicalHeight = lh
                lastDpi = dpi
                renderer.onResize(lw, lh, dpi)
                requestRepaint()
            }
        })

        skiaLayer.addMouseMotionListener(object : MouseMotionAdapter() {
            override fun mouseMoved(e: MouseEvent) {
                renderer.onPointerMove(e.x.toFloat(), e.y.toFloat())
            }

            override fun mouseDragged(e: MouseEvent) {
                renderer.onPointerMove(e.x.toFloat(), e.y.toFloat())
            }
        })

        skiaLayer.addMouseListener(object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                skiaLayer.requestFocusInWindow()
                mapMouseButton(e.button)?.let { btn ->
                    renderer.onPointerButton(btn, pressed = true, e.x.toFloat(), e.y.toFloat())
                }
            }

            override fun mouseReleased(e: MouseEvent) {
                mapMouseButton(e.button)?.let { btn ->
                    renderer.onPointerButton(btn, pressed = false, e.x.toFloat(), e.y.toFloat())
                }
            }
        })

        skiaLayer.addMouseWheelListener { e: MouseWheelEvent ->
            val scroll = -e.preciseWheelRotation.toFloat()
            if (e.isShiftDown) {
                renderer.onWheel(scroll, 0f, e.x.toFloat(), e.y.toFloat())
            } else {
                renderer.onWheel(0f, scroll, e.x.toFloat(), e.y.toFloat())
            }
        }

        skiaLayer.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                renderer.onKey(e.keyCode, pressed = true, modifiers = e.modifiersEx)
            }

            override fun keyReleased(e: KeyEvent) {
                renderer.onKey(e.keyCode, pressed = false, modifiers = e.modifiersEx)
            }

            override fun keyTyped(e: KeyEvent) {
                val ch = e.keyChar
                if (ch != KeyEvent.CHAR_UNDEFINED && !ch.isISOControl()) {
                    renderer.onTextInput(ch.toString())
                }
            }
        })

        skiaLayer.addFocusListener(object : FocusAdapter() {
            override fun focusGained(e: FocusEvent) {
                renderer.onFocusChanged(true)
            }

            override fun focusLost(e: FocusEvent) {
                renderer.onFocusChanged(false)
            }
        })

        addComponentListener(object : ComponentAdapter() {
            override fun componentShown(e: ComponentEvent) {
                if (disposed || skiaLayer.width <= 0 || skiaLayer.height <= 0) return
                val lw = skiaLayer.width
                val lh = skiaLayer.height
                val dpi = skiaLayer.contentScale
                lastLogicalWidth = lw
                lastLogicalHeight = lh
                lastDpi = dpi
                renderer.onResize(lw, lh, dpi)
                requestRepaint()
            }
        })

        add(skiaLayer, BorderLayout.CENTER)
        renderer.onAttach(this)
    }

    override fun requestRepaint() {
        if (disposed) return
        if (redrawScheduled.compareAndSet(false, true)) {
            SwingUtilities.invokeLater {
                redrawScheduled.set(false)
                if (!disposed) {
                    skiaLayer.needRedraw()
                }
            }
        }
    }

    override fun setCursor(cursor: SkikoCursor) {
        val awtType = when (cursor) {
            SkikoCursor.DEFAULT -> Cursor.DEFAULT_CURSOR
            SkikoCursor.HAND -> Cursor.HAND_CURSOR
            SkikoCursor.TEXT -> Cursor.TEXT_CURSOR
            SkikoCursor.CROSSHAIR -> Cursor.CROSSHAIR_CURSOR
            SkikoCursor.RESIZE_EW -> Cursor.E_RESIZE_CURSOR
            SkikoCursor.RESIZE_NS -> Cursor.N_RESIZE_CURSOR
            SkikoCursor.RESIZE_NWSE -> Cursor.NW_RESIZE_CURSOR
            SkikoCursor.RESIZE_NESW -> Cursor.NE_RESIZE_CURSOR
        }
        SwingUtilities.invokeLater {
            if (!disposed) {
                skiaLayer.cursor = Cursor.getPredefinedCursor(awtType)
            }
        }
    }

    override fun close() {
        SwingUtilities.invokeLater {
            onCloseRequested()
        }
    }

    fun requestEditorFocus() {
        SwingUtilities.invokeLater {
            if (!disposed) {
                skiaLayer.requestFocusInWindow()
            }
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        runCatching { renderer.onDetach() }
        runCatching { skiaLayer.dispose() }
    }

    private fun mapMouseButton(awtButton: Int): Int? = when (awtButton) {
        MouseEvent.BUTTON1 -> 0
        MouseEvent.BUTTON3 -> 1
        MouseEvent.BUTTON2 -> 2
        else -> null
    }
}
