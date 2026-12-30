/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui.util.icon

import org.deltacv.eocvsim.plugin.api.ApiIcon
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Arc2D
import java.awt.geom.Ellipse2D
import java.awt.geom.Line2D
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import javax.swing.Icon
import javax.swing.UIManager

/**
 * Vector Swing [Icon] resolver for UI-agnostic [ApiIcon] descriptors.
 */
object SwingApiIcons {

    @JvmOverloads
    fun resolve(apiIcon: ApiIcon?, size: Int = 14, color: Color? = null): Icon? {
        if (apiIcon == null) return null
        return VectorApiIcon(apiIcon, size, color)
    }

    private class VectorApiIcon(
        private val apiIcon: ApiIcon,
        private val size: Int,
        private val fixedColor: Color?
    ) : Icon {
        override fun getIconWidth(): Int = size
        override fun getIconHeight(): Int = size

        override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
                g2.color = fixedColor ?: c?.foreground ?: UIManager.getColor("Label.foreground") ?: Color.LIGHT_GRAY
                val scale = size / 24.0
                g2.translate(x.toDouble(), y.toDouble())
                g2.scale(scale, scale)
                g2.stroke = BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                drawIcon(g2, apiIcon)
            } finally {
                g2.dispose()
            }
        }

        private fun drawIcon(g2: Graphics2D, icon: ApiIcon) {
            when (icon) {
                ApiIcon.EDIT -> {
                    g2.draw(Line2D.Double(12.0, 20.0, 21.0, 20.0))
                    val p = Path2D.Double().apply {
                        moveTo(16.5, 3.5)
                        lineTo(20.5, 7.5)
                        lineTo(7.5, 20.5)
                        lineTo(3.5, 20.5)
                        lineTo(3.5, 16.5)
                        closePath()
                    }
                    g2.draw(p)
                }
                ApiIcon.GRAPH -> {
                    g2.draw(RoundRectangle2D.Double(3.0, 3.0, 6.0, 6.0, 2.0, 2.0))
                    g2.draw(RoundRectangle2D.Double(15.0, 9.0, 6.0, 6.0, 2.0, 2.0))
                    g2.draw(RoundRectangle2D.Double(3.0, 15.0, 6.0, 6.0, 2.0, 2.0))
                    val p = Path2D.Double().apply {
                        moveTo(9.0, 6.0)
                        lineTo(12.5, 6.0)
                        lineTo(12.5, 12.0)
                        lineTo(15.0, 12.0)
                        moveTo(9.0, 18.0)
                        lineTo(12.5, 18.0)
                        lineTo(12.5, 12.0)
                    }
                    g2.draw(p)
                }
                ApiIcon.CODE -> {
                    val left = Path2D.Double().apply {
                        moveTo(8.0, 6.0)
                        lineTo(2.0, 12.0)
                        lineTo(8.0, 18.0)
                    }
                    val right = Path2D.Double().apply {
                        moveTo(16.0, 6.0)
                        lineTo(22.0, 12.0)
                        lineTo(16.0, 18.0)
                    }
                    g2.draw(left)
                    g2.draw(right)
                }
                ApiIcon.PLAY -> {
                    val p = Path2D.Double().apply {
                        moveTo(6.0, 3.0)
                        lineTo(20.0, 12.0)
                        lineTo(6.0, 21.0)
                        closePath()
                    }
                    g2.draw(p)
                }
                ApiIcon.STOP -> {
                    g2.draw(RoundRectangle2D.Double(5.0, 5.0, 14.0, 14.0, 3.0, 3.0))
                }
                ApiIcon.PAUSE -> {
                    g2.draw(RoundRectangle2D.Double(6.0, 4.0, 4.0, 16.0, 1.5, 1.5))
                    g2.draw(RoundRectangle2D.Double(14.0, 4.0, 4.0, 16.0, 1.5, 1.5))
                }
                ApiIcon.REFRESH -> {
                    g2.draw(Arc2D.Double(3.0, 3.0, 18.0, 18.0, 45.0, 270.0, Arc2D.OPEN))
                    val arrow = Path2D.Double().apply {
                        moveTo(21.0, 3.0)
                        lineTo(21.0, 9.0)
                        lineTo(15.0, 9.0)
                    }
                    g2.draw(arrow)
                }
                ApiIcon.SETTINGS, ApiIcon.WRENCH -> {
                    g2.draw(Ellipse2D.Double(4.0, 4.0, 16.0, 16.0))
                    g2.draw(Ellipse2D.Double(9.0, 9.0, 6.0, 6.0))
                }
                ApiIcon.TRASH -> {
                    g2.draw(Line2D.Double(3.0, 6.0, 21.0, 6.0))
                    g2.draw(RoundRectangle2D.Double(5.0, 6.0, 14.0, 14.0, 2.0, 2.0))
                    g2.draw(RoundRectangle2D.Double(8.0, 2.5, 8.0, 3.5, 1.5, 1.5))
                }
                ApiIcon.PLUS -> {
                    g2.draw(Line2D.Double(5.0, 12.0, 19.0, 12.0))
                    g2.draw(Line2D.Double(12.0, 5.0, 12.0, 19.0))
                }
                ApiIcon.MINUS -> {
                    g2.draw(Line2D.Double(5.0, 12.0, 19.0, 12.0))
                }
                ApiIcon.SEARCH -> {
                    g2.draw(Ellipse2D.Double(3.0, 3.0, 14.0, 14.0))
                    g2.draw(Line2D.Double(15.0, 15.0, 21.0, 21.0))
                }
                ApiIcon.FOLDER -> {
                    val p = Path2D.Double().apply {
                        moveTo(3.0, 6.0)
                        lineTo(9.0, 6.0)
                        lineTo(11.0, 8.0)
                        lineTo(21.0, 8.0)
                        lineTo(21.0, 19.0)
                        lineTo(3.0, 19.0)
                        closePath()
                    }
                    g2.draw(p)
                }
                ApiIcon.FILE -> {
                    val p = Path2D.Double().apply {
                        moveTo(6.0, 2.0)
                        lineTo(14.0, 2.0)
                        lineTo(19.0, 7.0)
                        lineTo(19.0, 21.0)
                        lineTo(6.0, 21.0)
                        closePath()
                    }
                    g2.draw(p)
                }
                ApiIcon.OPEN_EXTERNAL -> {
                    g2.draw(Line2D.Double(10.0, 14.0, 21.0, 3.0))
                    val arrow = Path2D.Double().apply {
                        moveTo(15.0, 3.0)
                        lineTo(21.0, 3.0)
                        lineTo(21.0, 9.0)
                    }
                    g2.draw(arrow)
                    val box = Path2D.Double().apply {
                        moveTo(18.0, 13.0)
                        lineTo(18.0, 20.0)
                        lineTo(4.0, 20.0)
                        lineTo(4.0, 6.0)
                        lineTo(11.0, 6.0)
                    }
                    g2.draw(box)
                }
                ApiIcon.DOWNLOAD -> {
                    g2.draw(Line2D.Double(12.0, 3.0, 12.0, 15.0))
                    val arrow = Path2D.Double().apply {
                        moveTo(7.0, 10.0)
                        lineTo(12.0, 15.0)
                        lineTo(17.0, 10.0)
                    }
                    g2.draw(arrow)
                    g2.draw(Line2D.Double(4.0, 20.0, 20.0, 20.0))
                }
                ApiIcon.UPLOAD -> {
                    g2.draw(Line2D.Double(12.0, 15.0, 12.0, 3.0))
                    val arrow = Path2D.Double().apply {
                        moveTo(7.0, 8.0)
                        lineTo(12.0, 3.0)
                        lineTo(17.0, 8.0)
                    }
                    g2.draw(arrow)
                    g2.draw(Line2D.Double(4.0, 20.0, 20.0, 20.0))
                }
                ApiIcon.EYE -> {
                    g2.draw(Arc2D.Double(2.0, 6.0, 20.0, 12.0, 0.0, 180.0, Arc2D.OPEN))
                    g2.draw(Arc2D.Double(2.0, 6.0, 20.0, 12.0, 180.0, 180.0, Arc2D.OPEN))
                    g2.draw(Ellipse2D.Double(9.5, 9.5, 5.0, 5.0))
                }
                ApiIcon.LOCK -> {
                    g2.draw(RoundRectangle2D.Double(4.0, 11.0, 16.0, 10.0, 3.0, 3.0))
                    g2.draw(Arc2D.Double(7.0, 4.0, 10.0, 14.0, 0.0, 180.0, Arc2D.OPEN))
                }
                ApiIcon.UNLOCK -> {
                    g2.draw(RoundRectangle2D.Double(4.0, 11.0, 16.0, 10.0, 3.0, 3.0))
                    g2.draw(Arc2D.Double(7.0, 4.0, 10.0, 14.0, 35.0, 145.0, Arc2D.OPEN))
                }
                ApiIcon.INFO -> {
                    g2.draw(Ellipse2D.Double(2.0, 2.0, 20.0, 20.0))
                    g2.draw(Line2D.Double(12.0, 11.0, 12.0, 17.0))
                    g2.draw(Line2D.Double(12.0, 7.5, 12.0, 8.0))
                }
                ApiIcon.WARNING -> {
                    val tri = Path2D.Double().apply {
                        moveTo(12.0, 3.0)
                        lineTo(22.0, 20.0)
                        lineTo(2.0, 20.0)
                        closePath()
                    }
                    g2.draw(tri)
                    g2.draw(Line2D.Double(12.0, 9.0, 12.0, 14.0))
                    g2.draw(Line2D.Double(12.0, 17.0, 12.0, 17.5))
                }
                ApiIcon.CHECK -> {
                    val p = Path2D.Double().apply {
                        moveTo(4.0, 12.0)
                        lineTo(10.0, 18.0)
                        lineTo(20.0, 6.0)
                    }
                    g2.draw(p)
                }
                ApiIcon.CLOSE -> {
                    g2.draw(Line2D.Double(6.0, 6.0, 18.0, 18.0))
                    g2.draw(Line2D.Double(18.0, 6.0, 6.0, 18.0))
                }
                ApiIcon.SPARKLES -> {
                    g2.draw(Line2D.Double(12.0, 3.0, 12.0, 21.0))
                    g2.draw(Line2D.Double(3.0, 12.0, 21.0, 12.0))
                    g2.draw(Line2D.Double(6.5, 6.5, 17.5, 17.5))
                    g2.draw(Line2D.Double(17.5, 6.5, 6.5, 17.5))
                }
            }
        }
    }
}
