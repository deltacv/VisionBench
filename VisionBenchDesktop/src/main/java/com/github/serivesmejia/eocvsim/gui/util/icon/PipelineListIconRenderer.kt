/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui.util.icon

import com.github.serivesmejia.eocvsim.gui.EOCVSimIconLibrary
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.pipeline.PipelineSource
import java.awt.BorderLayout
import java.awt.Component
import java.awt.FontMetrics
import javax.swing.BorderFactory
import javax.swing.DefaultListCellRenderer
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel

class PipelineListIconRenderer(
    private val pipelineManager: PipelineManager,
    private val indexMapProvider: () -> Map<Int, Int>,
    private val prefixesProvider: () -> Map<Int, String>,
    private val hoveredRowProvider: () -> Int = { -1 }
) : DefaultListCellRenderer() {

    constructor(
        pipelineManager: PipelineManager,
        indexMapProvider: () -> Map<Int, Int>
    ) : this(pipelineManager, indexMapProvider, { emptyMap() }, { -1 })

    private val gearsIcon  by EOCVSimIconLibrary.icoGears.lazyResized(15, 15)
    private val hammerIcon by EOCVSimIconLibrary.icoHammer.lazyResized(15, 15)

    private val rowPanel = JPanel(BorderLayout(4, 0)).apply {
        isOpaque = true
    }
    private val actionIconLabel = JLabel().apply {
        border = BorderFactory.createEmptyBorder(0, 2, 0, 6)
        isVisible = false
    }

    override fun getListCellRendererComponent(
        list: JList<*>,
        value: Any,
        index: Int,
        isSelected: Boolean,
        cellHasFocus: Boolean
    ): Component {
        val label = super.getListCellRendererComponent(
            list, value, index, isSelected, cellHasFocus
        ) as JLabel

        label.toolTipText = null
        actionIconLabel.isVisible = false
        actionIconLabel.icon = null

        var rowToolTip: String? = null
        var hasAction = false

        try {
            val managerIdx = indexMapProvider()[index]
            if (managerIdx != null && managerIdx in pipelineManager.pipelines.indices) {
                val data = pipelineManager.pipelines[managerIdx]
                val action = pipelineManager.getPipelineAction(data.clazz)

                val iconColor = if (isSelected) list.selectionForeground else list.foreground
                val fullName = data.clazz.name
                rowToolTip = if (action?.tooltip != null) {
                    "$fullName — ${action.tooltip}"
                } else {
                    fullName
                }
                label.icon = SwingApiIcons.resolve(action?.apiIcon, 15, iconColor)
                    ?: action?.icon
                    ?: when (data.source) {
                        PipelineSource.COMPILED_ON_RUNTIME, PipelineSource.PLUGIN -> gearsIcon
                        else -> hammerIcon
                    }

                if (action != null && (index == hoveredRowProvider() || isSelected)) {
                    val actIcon = SwingApiIcons.resolve(action.apiIcon, 14, iconColor) ?: action.icon
                    if (actIcon != null) {
                        actionIconLabel.icon = actIcon
                        actionIconLabel.isVisible = true
                        hasAction = true
                    }
                }

                val prefix = prefixesProvider()[managerIdx].orEmpty()
                if (prefix.isNotEmpty()) {
                    val simpleName = data.clazz.simpleName
                    val actionReserve = if (hasAction) 28 else 0
                    val availableW = (list.parent?.width?.takeIf { it > 0 }
                        ?: list.width.takeIf { it > 0 }
                        ?: 240) - 36 - actionReserve
                    val fm = label.getFontMetrics(label.font)
                    val fittedPrefix = fitPrefixToKeepNameVisible(prefix, simpleName, fm, availableW)
                    val mutedHex = if (isSelected) "#cbd5e1" else "#8e9297"
                    label.text = if (fittedPrefix.isNotEmpty()) {
                        "<html><span style='color:$mutedHex'>${escapeHtml(fittedPrefix)}</span>${escapeHtml(simpleName)}</html>"
                    } else {
                        simpleName
                    }
                }
            }
        } catch (_: Exception) { }

        rowPanel.background = label.background
        rowPanel.foreground = label.foreground
        rowPanel.border = label.border
        label.border = BorderFactory.createEmptyBorder()
        rowPanel.toolTipText = rowToolTip
        label.toolTipText = rowToolTip

        rowPanel.removeAll()
        rowPanel.add(label, BorderLayout.CENTER)
        if (hasAction) {
            rowPanel.add(actionIconLabel, BorderLayout.EAST)
        }

        return rowPanel
    }

    private fun fitPrefixToKeepNameVisible(
        prefix: String,
        simpleName: String,
        fm: FontMetrics,
        availableW: Int
    ): String {
        val nameW = fm.stringWidth(simpleName)
        val remainingW = availableW - nameW
        if (remainingW <= fm.stringWidth("../")) return ""
        if (fm.stringWidth(prefix) <= remainingW) return prefix

        var trimmed = prefix
        while (trimmed.length > 2 && fm.stringWidth("..$trimmed") > remainingW) {
            trimmed = trimmed.drop(1)
        }
        return if (fm.stringWidth("..$trimmed") <= remainingW) "..$trimmed" else ""
    }

    private fun escapeHtml(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

}
