/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui.component.visualizer

import java.awt.Color
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.Timer

/**
 * Swing equivalent of the webapp's `InitializingIndicator.svelte`.
 * Waits 800ms before showing the animated `0 o o` indicator so fast opens do not flicker.
 */
class InitializingIndicatorPanel(
    label: String = "Initializing"
) : JPanel(GridBagLayout()) {

    companion object {
        private val FRAMES = arrayOf("0 o o", "o 0 o", "o o 0", "o 0 o")
        private val BG_COLOR = Color(0x14, 0x14, 0x17)
        private val SKY_400 = Color(56, 189, 248)
        private val ZINC_400 = Color(161, 161, 170)
    }

    private var frameIndex = 0

    private val dotsLabel = JLabel(FRAMES[0]).apply {
        font = Font(Font.MONOSPACED, Font.PLAIN, 14)
        foreground = SKY_400
        isVisible = false
    }

    private val textLabel = JLabel(label).apply {
        font = font.deriveFont(12f)
        foreground = ZINC_400
        isVisible = false
    }

    private val animTimer = Timer(200) {
        frameIndex = (frameIndex + 1) % FRAMES.size
        dotsLabel.text = FRAMES[frameIndex]
    }

    private val delayTimer = Timer(800) {
        dotsLabel.isVisible = true
        textLabel.isVisible = true
        animTimer.start()
        revalidate()
        repaint()
    }.apply {
        isRepeats = false
    }

    init {
        background = BG_COLOR
        isOpaque = true

        add(dotsLabel, GridBagConstraints().apply {
            gridx = 0
            gridy = 0
            insets = Insets(0, 0, 6, 0)
        })
        add(textLabel, GridBagConstraints().apply {
            gridx = 0
            gridy = 1
        })

        delayTimer.start()
    }

    fun stop() {
        delayTimer.stop()
        animTimer.stop()
    }

    override fun removeNotify() {
        stop()
        super.removeNotify()
    }
}
