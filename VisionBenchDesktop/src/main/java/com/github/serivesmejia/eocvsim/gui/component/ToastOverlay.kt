/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui.component

import com.github.serivesmejia.eocvsim.gui.util.icon.SwingApiIcons
import org.deltacv.eocvsim.plugin.api.ApiIcon
import org.deltacv.eocvsim.plugin.api.NotificationLevel
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JFrame
import javax.swing.JLabel
import javax.swing.JLayeredPane
import javax.swing.JPanel
import javax.swing.SwingUtilities
import javax.swing.Timer

/**
 * Non-blocking bottom-right toast notification stack attached to a [JFrame]'s layered pane.
 */
class ToastOverlay(private val frame: JFrame) {

    private val container = JPanel().apply {
        isOpaque = false
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
    }

    init {
        val layered = frame.layeredPane
        layered.add(container, JLayeredPane.POPUP_LAYER)
        reposition()

        layered.addComponentListener(object : ComponentAdapter() {
            override fun componentResized(e: ComponentEvent?) = reposition()
        })
    }

    fun showToast(message: String, level: NotificationLevel, icon: ApiIcon? = null) {
        SwingUtilities.invokeLater {
            val (bg, borderColor, fg) = when (level) {
                NotificationLevel.SUCCESS -> Triple(Color(16, 48, 34), Color(52, 211, 153), Color(209, 250, 229))
                NotificationLevel.WARNING -> Triple(Color(56, 38, 12), Color(245, 158, 11), Color(254, 243, 199))
                NotificationLevel.ERROR -> Triple(Color(64, 20, 26), Color(244, 63, 94), Color(255, 228, 230))
                NotificationLevel.INFO -> Triple(Color(24, 24, 27), Color(82, 82, 91), Color(244, 244, 245))
            }

            val toastPanel = JPanel(BorderLayout(8, 0)).apply {
                background = bg
                border = BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(borderColor, 1, true),
                    BorderFactory.createEmptyBorder(8, 12, 8, 12)
                )
                maximumSize = Dimension(360, 80)
            }

            val resolvedIcon = SwingApiIcons.resolve(
                icon ?: when (level) {
                    NotificationLevel.SUCCESS -> ApiIcon.CHECK
                    NotificationLevel.WARNING -> ApiIcon.WARNING
                    NotificationLevel.ERROR -> ApiIcon.CLOSE
                    NotificationLevel.INFO -> ApiIcon.INFO
                },
                size = 14,
                color = fg
            )

            val label = JLabel(message, resolvedIcon, JLabel.LEFT).apply {
                foreground = fg
                font = font.deriveFont(Font.PLAIN, 12f)
                iconTextGap = 8
            }
            toastPanel.add(label, BorderLayout.CENTER)

            val wrapper = JPanel(BorderLayout()).apply {
                isOpaque = false
                border = BorderFactory.createEmptyBorder(0, 0, 6, 0)
                add(toastPanel, BorderLayout.EAST)
            }

            container.add(wrapper)
            reposition()

            Timer(3500) {
                container.remove(wrapper)
                reposition()
            }.apply {
                isRepeats = false
                start()
            }
        }
    }

    private fun reposition() {
        val layered = frame.layeredPane
        val pref = container.preferredSize
        val w = maxOf(pref.width, 380)
        val h = pref.height
        val x = maxOf(0, layered.width - w - 16)
        val y = maxOf(0, layered.height - h - 16)
        container.setBounds(x, y, w, h)
        container.revalidate()
        container.repaint()
    }
}
