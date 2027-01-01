/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui.util.icon

import com.github.serivesmejia.eocvsim.gui.EOCVSimIconLibrary
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.pipeline.PipelineSource
import java.awt.Component
import javax.swing.DefaultListCellRenderer
import javax.swing.JLabel
import javax.swing.JList

class PipelineListIconRenderer(
    private val pipelineManager: PipelineManager,
    private val indexMapProvider: () -> Map<Int, Int>
) : DefaultListCellRenderer() {

    private val gearsIcon  by EOCVSimIconLibrary.icoGears.lazyResized(15, 15)
    private val hammerIcon by EOCVSimIconLibrary.icoHammer.lazyResized(15, 15)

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

        try {
            val managerIdx = indexMapProvider()[index]
            if (managerIdx != null && managerIdx in pipelineManager.pipelines.indices) {
                val data = pipelineManager.pipelines[managerIdx]
                val action = pipelineManager.getPipelineAction(data.clazz)

                val iconColor = if (isSelected) list.selectionForeground else list.foreground
                label.toolTipText = action?.tooltip
                label.icon = SwingApiIcons.resolve(action?.apiIcon, 15, iconColor)
                    ?: action?.icon
                    ?: when (data.source) {
                        PipelineSource.COMPILED_ON_RUNTIME, PipelineSource.PLUGIN -> gearsIcon
                        else -> hammerIcon
                    }
            }
        } catch (_: Exception) { }

        return label
    }

}
