/*
 * Copyright (c) 2021 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui.component.visualizer.pipeline

import com.github.serivesmejia.eocvsim.gui.DialogFactory
import com.github.serivesmejia.eocvsim.gui.Visualizer
import com.github.serivesmejia.eocvsim.output.RecordingManager
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.util.FileFilters
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Insets
import java.io.File
import javax.swing.JPanel
import javax.swing.JToggleButton
import javax.swing.filechooser.FileFilter

class PipelineSelectorButtonsPanel : JPanel(FlowLayout(FlowLayout.RIGHT, 4, 0)), KoinComponent {

    private val pipelineManager: PipelineManager by inject()
    private val recordingManager: RecordingManager by inject()
    private val onMainUpdate: EventHandler by inject(named("onMainLoop"))

    private val dialogFactory: DialogFactory by inject()
    private val visualizer: Visualizer by inject()

    val pipelinePauseBtt: JToggleButton = object : JToggleButton("Pause") {
        override fun getPreferredSize(): Dimension {
            val current = super.getPreferredSize()
            val fm = getFontMetrics(font)
            val maxTextW = maxOf(fm.stringWidth("Pause"), fm.stringWidth("Resume"))
            val currentTextW = fm.stringWidth(text ?: "")
            return Dimension(current.width + (maxTextW - currentTextW), current.height)
        }
    }.apply {
        isFocusPainted = false
        margin = Insets(2, 8, 2, 8)
        font = font.deriveFont(11.5f)
        putClientProperty("JButton.buttonType", "roundRect")
    }
    val pipelineRecordBtt = JToggleButton("Record").apply {
        isFocusPainted = false
        margin = Insets(2, 8, 2, 8)
        font = font.deriveFont(11.5f)
        putClientProperty("JButton.buttonType", "roundRect")
    }

    init {
        isOpaque = false
        pipelinePauseBtt.addActionListener {
            onMainUpdate.once { pipelineManager.setPaused(pipelinePauseBtt.isSelected) }
        }

        pipelinePauseBtt.addChangeListener {
            pipelinePauseBtt.text = if (pipelinePauseBtt.isSelected) "Resume" else "Pause"
        }

        pipelineRecordBtt.addActionListener {
            onMainUpdate.once {
                if (pipelineRecordBtt.isSelected) {
                    if (!recordingManager.isCurrentlyRecording()) recordingManager.startRecordingSession()
                } else {
                    if (recordingManager.isCurrentlyRecording()) {
                        val session = recordingManager.stopRecordingSession()
                        if (session != null) {
                            pipelineRecordBtt.isEnabled = false
                            dialogFactory.createFileChooser(
                                visualizer.frame,
                                DialogFactory.FileChooser.Mode.SAVE_FILE_SELECT,
                                "",
                                FileFilters.recordedVideoFilter
                            ).addCloseListener { _: Int, file: File?, _: FileFilter? ->
                                recordingManager.finishRecordingSave(session, file)
                                onMainUpdate.once {
                                    pipelineRecordBtt.isEnabled = true
                                }
                            }
                        }
                    }
                }
            }
        }

        add(pipelinePauseBtt)
        add(pipelineRecordBtt)
    }

}
