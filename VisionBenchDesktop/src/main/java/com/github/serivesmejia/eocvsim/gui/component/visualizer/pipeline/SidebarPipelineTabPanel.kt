/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui.component.visualizer.pipeline

import com.github.serivesmejia.eocvsim.pipeline.PipelineManager

import com.github.serivesmejia.eocvsim.gui.component.visualizer.SidebarPanel
import com.github.serivesmejia.eocvsim.gui.component.visualizer.TelemetryPanel
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets

import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class SidebarPipelineTabPanel : SidebarPanel.TabJPanel(), KoinComponent {

    private val pipelineManager: PipelineManager by inject()

    val pipelineSelectorPanel = PipelineSelectorPanel()
    val sourceSelectorPanel = SourceSelectorPanel()

    val telemetryPanel = TelemetryPanel()

    private val gbl = GridBagLayout()

    private val pipelineConstraints = GridBagConstraints().apply {
        gridx = 0
        gridy = 0
        weightx = 1.0
        weighty = 0.0
        fill = GridBagConstraints.HORIZONTAL
        insets = Insets(10, 14, 6, 14)
    }

    private val sourceConstraints = GridBagConstraints().apply {
        gridx = 0
        gridy = 1
        weightx = 1.0
        weighty = 0.0
        fill = GridBagConstraints.HORIZONTAL
        insets = Insets(6, 14, 6, 14)
    }

    private val telemetryConstraints = GridBagConstraints().apply {
        gridx = 0
        gridy = 2
        weightx = 1.0
        weighty = 1.0
        fill = GridBagConstraints.BOTH
        insets = Insets(6, 14, 10, 14)
    }

    init {
        font = font.deriveFont(Font.PLAIN, 14f)

        /* Pipeline Tab */
        layout = gbl

        add(pipelineSelectorPanel, pipelineConstraints)
        add(sourceSelectorPanel, sourceConstraints)
        add(telemetryPanel, telemetryConstraints)

        pipelineSelectorPanel.onExpandedChange = { expanded ->
            if (expanded && sourceSelectorPanel.isExpanded) {
                sourceSelectorPanel.isExpanded = false
            }
            updateSectionWeights()
        }

        sourceSelectorPanel.onExpandedChange = { expanded ->
            if (expanded && pipelineSelectorPanel.isExpanded) {
                pipelineSelectorPanel.isExpanded = false
            }
            updateSectionWeights()
        }
    }

    private fun updateSectionWeights() {
        val pipelineOpen = pipelineSelectorPanel.isExpanded
        val sourceOpen = sourceSelectorPanel.isExpanded

        pipelineConstraints.weighty = if (pipelineOpen) 1.0 else 0.0
        pipelineConstraints.fill = if (pipelineOpen) GridBagConstraints.BOTH else GridBagConstraints.HORIZONTAL

        sourceConstraints.weighty = if (sourceOpen) 1.0 else 0.0
        sourceConstraints.fill = if (sourceOpen) GridBagConstraints.BOTH else GridBagConstraints.HORIZONTAL

        telemetryConstraints.weighty = if (pipelineOpen || sourceOpen) 0.85 else 1.0

        gbl.setConstraints(pipelineSelectorPanel, pipelineConstraints)
        gbl.setConstraints(sourceSelectorPanel, sourceConstraints)
        gbl.setConstraints(telemetryPanel, telemetryConstraints)

        revalidate()
        repaint()
    }

    override fun onActivated() {
        pipelineSelectorPanel.isActive = true
        pipelineManager.onUpdate.once {
            pipelineManager.changePipeline(0)
        }
    }

    override fun onDeactivated() {
        pipelineSelectorPanel.isActive = false
    }

}
