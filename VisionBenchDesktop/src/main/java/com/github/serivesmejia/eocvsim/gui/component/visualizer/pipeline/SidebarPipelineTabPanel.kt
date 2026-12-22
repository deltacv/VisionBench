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

    init {
        font = font.deriveFont(Font.PLAIN, 14f)

        /* Pipeline Tab */
        layout = GridBagLayout()

        add(pipelineSelectorPanel, GridBagConstraints().apply {
            gridx = 0
            gridy = 0

            weightx = 1.0
            weighty = 1.0
            fill = GridBagConstraints.BOTH

            insets = Insets(10, 14, 6, 14)
        })

        add(sourceSelectorPanel, GridBagConstraints().apply {
            gridx = 0
            gridy = 1

            weightx = 1.0
            weighty = 1.0
            fill = GridBagConstraints.BOTH

            insets = Insets(6, 14, 6, 14)
        })

        add(telemetryPanel, GridBagConstraints().apply {
            gridx = 0
            gridy = 2

            weightx = 1.0
            weighty = 0.85
            fill = GridBagConstraints.BOTH

            insets = Insets(6, 14, 10, 14)
        })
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
