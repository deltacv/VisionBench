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
import java.awt.GridLayout
import java.io.File
import javax.swing.JPanel
import javax.swing.JToggleButton
import javax.swing.filechooser.FileFilter

class PipelineSelectorButtonsPanel : JPanel(GridLayout(1, 2, 6, 0)), KoinComponent {

    private val pipelineManager: PipelineManager by inject()
    private val recordingManager: RecordingManager by inject()
    private val onMainUpdate: EventHandler by inject(named("onMainLoop"))

    private val dialogFactory: DialogFactory by inject()
    private val visualizer: Visualizer by inject()

    val pipelinePauseBtt = JToggleButton("Pause")
    val pipelineRecordBtt = JToggleButton("Record")

    init {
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
