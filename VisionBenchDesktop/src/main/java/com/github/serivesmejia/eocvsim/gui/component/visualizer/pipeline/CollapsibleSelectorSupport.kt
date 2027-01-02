/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui.component.visualizer.pipeline

import java.awt.BasicStroke
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Color
import java.awt.Component
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Insets
import java.awt.RenderingHints
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import javax.swing.BorderFactory
import javax.swing.BoxLayout
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JSeparator
import javax.swing.JTextField
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.border.AbstractBorder
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

internal class ChevronIcon(
    private val size: Int = 14,
    private val up: Boolean = false,
    private val fixedColor: Color? = null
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
            g2.stroke = BasicStroke(2.0f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            val path = Path2D.Double().apply {
                if (up) {
                    moveTo(6.0, 15.0)
                    lineTo(12.0, 9.0)
                    lineTo(18.0, 15.0)
                } else {
                    moveTo(6.0, 9.0)
                    lineTo(12.0, 15.0)
                    lineTo(18.0, 9.0)
                }
            }
            g2.draw(path)
        } finally {
            g2.dispose()
        }
    }
}

internal class RoundedBoxBorder(
    var borderColor: Color,
    private val arc: Int = 12,
    private val thickness: Int = 1
) : AbstractBorder() {
    override fun paintBorder(c: Component?, g: Graphics, x: Int, y: Int, width: Int, height: Int) {
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.color = borderColor
            g2.stroke = BasicStroke(thickness.toFloat())
            val offset = thickness / 2.0
            g2.draw(
                RoundRectangle2D.Double(
                    x + offset,
                    y + offset,
                    (width - thickness).coerceAtLeast(0).toDouble(),
                    (height - thickness).coerceAtLeast(0).toDouble(),
                    arc.toDouble(),
                    arc.toDouble()
                )
            )
        } finally {
            g2.dispose()
        }
    }

    override fun getBorderInsets(c: Component?): Insets = Insets(thickness, thickness, thickness, thickness)
    override fun getBorderInsets(c: Component?, insets: Insets): Insets {
        insets.set(thickness, thickness, thickness, thickness)
        return insets
    }
}

/**
 * Reusable collapsible selector box matching the VisionBench web UI:
 * - Collapsed: single clickable row showing active icon, active name, and down chevron.
 * - Expanded: search field pre-filled with active name (selected, not filtering until edited) + up chevron + list body.
 * - Escape key collapses the box.
 */
internal class CollapsibleSelectorBox(
    placeholder: String,
    private val emptyText: String,
    listBody: JComponent,
    topBanner: JComponent? = null,
    private val onFilterRefresh: () -> Unit,
    private val activeNameProvider: () -> String
) : JPanel(BorderLayout()) {

    companion object {
        private val ACCENT_SKY = Color(56, 189, 248)
        private val LOCKED_AMBER = Color(217, 119, 6)
        private const val CARD_COLLAPSED = "collapsed"
        private const val CARD_EXPANDED = "expanded"
    }

    private val defaultBorderColor: Color
        get() = UIManager.getColor("Component.borderColor") ?: Color(63, 63, 70)

    private val boxBorder = RoundedBoxBorder(defaultBorderColor)

    private val cardLayout = CardLayout()
    private val cardContainer = JPanel(cardLayout).apply { isOpaque = false }

    private val collapsedIconLabel = JLabel().apply { isVisible = false }
    private val collapsedTextLabel = JLabel(emptyText).apply {
        font = font.deriveFont(Font.BOLD, 12.5f)
    }
    private val collapsedChevronLabel = JLabel(ChevronIcon(14, up = false))

    private var collapsedHovered = false
    private val collapsedRow = object : JPanel(BorderLayout(8, 0)) {
        override fun paintComponent(g: Graphics) {
            super.paintComponent(g)
            if (collapsedHovered && !isLocked) {
                val g2 = g.create() as Graphics2D
                try {
                    val hover = UIManager.getColor("List.selectionBackground") ?: Color(255, 255, 255, 20)
                    g2.color = Color(hover.red, hover.green, hover.blue, 28)
                    g2.fillRect(0, 0, width, height)
                } finally {
                    g2.dispose()
                }
            }
        }
    }.apply {
        isOpaque = false
        border = BorderFactory.createEmptyBorder(7, 10, 7, 10)
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)

        val leftPanel = JPanel(BorderLayout(7, 0)).apply {
            isOpaque = false
            add(collapsedIconLabel, BorderLayout.WEST)
            add(collapsedTextLabel, BorderLayout.CENTER)
        }
        add(leftPanel, BorderLayout.CENTER)
        add(collapsedChevronLabel, BorderLayout.EAST)

        val hoverAndClick = object : MouseAdapter() {
            override fun mouseEntered(e: MouseEvent) {
                collapsedHovered = true
                repaint()
            }

            override fun mouseExited(e: MouseEvent) {
                collapsedHovered = false
                repaint()
            }

            override fun mouseClicked(e: MouseEvent) {
                if (SwingUtilities.isLeftMouseButton(e) && !isLocked) {
                    isExpanded = true
                }
            }
        }
        addMouseListener(hoverAndClick)
        leftPanel.addMouseListener(hoverAndClick)
        collapsedTextLabel.addMouseListener(hoverAndClick)
        collapsedIconLabel.addMouseListener(hoverAndClick)
    }

    private var suppressFilterEvents = false
    var filterEdited = false
        private set

    val filterField = JTextField().apply {
        putClientProperty("JTextField.placeholderText", placeholder)
        putClientProperty("JTextField.showClearButton", true)
        font = font.deriveFont(12.5f)
        border = BorderFactory.createEmptyBorder(4, 6, 4, 4)
        isOpaque = false
    }

    private val collapseButton = JButton(ChevronIcon(14, up = true, fixedColor = ACCENT_SKY)).apply {
        isBorderPainted = false
        isContentAreaFilled = false
        isFocusPainted = false
        margin = Insets(2, 6, 2, 6)
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        toolTipText = "Collapse"
        addActionListener { isExpanded = false }
    }

    private val expandedPanel = JPanel(BorderLayout()).apply {
        isOpaque = false

        val searchBar = JPanel(BorderLayout(4, 0)).apply {
            isOpaque = false
            border = BorderFactory.createEmptyBorder(3, 4, 3, 4)
            add(filterField, BorderLayout.CENTER)
            add(collapseButton, BorderLayout.EAST)
        }

        val topStack = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            add(searchBar)
            add(JSeparator())
        }

        add(topStack, BorderLayout.NORTH)
        add(listBody, BorderLayout.CENTER)
    }

    var onExpandedChange: ((Boolean) -> Unit)? = null

    var isLocked: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (value && isExpanded) {
                    isExpanded = false
                }
                collapsedRow.cursor = if (value) {
                    Cursor.getDefaultCursor()
                } else {
                    Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                }
                collapsedTextLabel.isEnabled = !value
                collapsedChevronLabel.isEnabled = !value
                updateBorderColor()
                repaint()
            }
        }

    var isExpanded: Boolean = false
        set(value) {
            if (value && isLocked) return
            if (field == value) return
            field = value
            if (value) {
                filterEdited = false
                setFilterTextSuppressed(activeNameProvider())
                cardLayout.show(cardContainer, CARD_EXPANDED)
                onFilterRefresh()
                SwingUtilities.invokeLater {
                    filterField.requestFocusInWindow()
                    filterField.selectAll()
                }
            } else {
                filterEdited = false
                setFilterTextSuppressed("")
                cardLayout.show(cardContainer, CARD_COLLAPSED)
                onFilterRefresh()
            }
            updateBorderColor()
            onExpandedChange?.invoke(value)
            revalidate()
            repaint()
        }

    init {
        isOpaque = false
        border = boxBorder

        if (topBanner != null) {
            add(topBanner, BorderLayout.NORTH)
        }

        cardContainer.add(collapsedRow, CARD_COLLAPSED)
        cardContainer.add(expandedPanel, CARD_EXPANDED)
        cardLayout.show(cardContainer, CARD_COLLAPSED)
        add(cardContainer, BorderLayout.CENTER)

        filterField.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent?) = onUserFilterEdit()
            override fun removeUpdate(e: DocumentEvent?) = onUserFilterEdit()
            override fun changedUpdate(e: DocumentEvent?) = onUserFilterEdit()
        })

        filterField.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode == KeyEvent.VK_ESCAPE) {
                    e.consume()
                    isExpanded = false
                }
            }
        })
    }

    fun activeQuery(): String {
        if (!filterEdited) return ""
        return filterField.text.trim().lowercase()
    }

    fun onItemSelected(name: String) {
        filterEdited = false
        setFilterTextSuppressed(name)
    }

    fun syncActiveDisplay(name: String?, icon: Icon?, tooltip: String? = null, htmlDisplay: String? = null) {
        val display = if (name.isNullOrBlank()) emptyText else name
        val tip = tooltip ?: display
        collapsedTextLabel.text = htmlDisplay ?: display
        collapsedTextLabel.toolTipText = tip
        collapsedRow.toolTipText = tip
        collapsedIconLabel.icon = icon
        collapsedIconLabel.isVisible = icon != null
        collapsedRow.revalidate()
        collapsedRow.repaint()
    }

    override fun getPreferredSize(): Dimension {
        val pref = super.getPreferredSize()
        return if (!isExpanded) {
            val collapsedPref = cardContainer.layout.preferredLayoutSize(cardContainer)
            val bannerH = if (componentCount > 1 && getComponent(0).isVisible) getComponent(0).preferredSize.height else 0
            val insets = border?.getBorderInsets(this) ?: Insets(0, 0, 0, 0)
            Dimension(pref.width, collapsedRow.preferredSize.height + bannerH + insets.top + insets.bottom)
        } else {
            pref
        }
    }

    private fun onUserFilterEdit() {
        if (suppressFilterEvents) return
        filterEdited = true
        onFilterRefresh()
    }

    private fun setFilterTextSuppressed(text: String) {
        suppressFilterEvents = true
        try {
            filterField.text = text
        } finally {
            suppressFilterEvents = false
        }
    }

    private fun updateBorderColor() {
        boxBorder.borderColor = when {
            isLocked -> LOCKED_AMBER
            isExpanded -> ACCENT_SKY
            else -> defaultBorderColor
        }
    }
}
