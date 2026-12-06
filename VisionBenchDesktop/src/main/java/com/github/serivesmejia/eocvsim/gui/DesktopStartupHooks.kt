/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui

import com.github.serivesmejia.eocvsim.Main
import com.github.serivesmejia.eocvsim.config.ConfigManager
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.util.ports.StartupHooks
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class DesktopStartupHooks : StartupHooks, KoinComponent {

    private val visualizer: Visualizer by inject()
    private val dialogFactory: DialogFactory by inject()
    private val configManager: ConfigManager by inject()

    override fun onBeforeInit(onCrash: EventHandler) {
        dialogFactory.createSplashScreen(visualizer.onInitFinished, onCrash)

        visualizer.onInitFinished {
            val config = configManager.config
            if (!config.flags.contains("hasShownIamA") || config.flags["hasShownIamA"] == false) {
                dialogFactory.createIAmA()
            } else if (!config.flags.contains("hasShownIamPaperVision") || config.flags["hasShownIamPaperVision"] == false) {
                dialogFactory.createIAmAPaperVision(false)
            } else if (config.flags["prefersPaperVision"] == true) {
                val indexOfTab = visualizer.sidebarPanel.indexOfTab("VisionGraph")
                if (indexOfTab >= 0) {
                    visualizer.sidebarPanel.selectedIndex = indexOfTab
                }
            }
        }
    }

    override fun awaitReady() {
        visualizer.joinInit()
    }

    override fun onAfterInit() {
        visualizer.sourceSelectorPanel.updateSourcesList()
        visualizer.sourceSelectorPanel.sourceSelector.selectedIndex = 0
        visualizer.sourceSelectorPanel.allowSourceSwitching = true

        visualizer.opModeSelectorPanel.updateOpModesList()
        visualizer.pipelineSelectorPanel.updatePipelinesList()

        visualizer.pipelineSelectorPanel.selectedIndex = 0
        visualizer.opModeSelectorPanel.selectedIndex = 0

        visualizer.pipelineSelectorPanel.allowPipelineSwitching = true
        visualizer.opModeSelectorPanel.allowOpModeSwitching = true
    }

    override fun restartEntrypoint(): Class<*> = Main::class.java
}
