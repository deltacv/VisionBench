/*
 * Copyright (c) 2021 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui.component.visualizer.pipeline

import com.github.serivesmejia.eocvsim.gui.DialogFactory
import com.github.serivesmejia.eocvsim.gui.Visualizer
import com.github.serivesmejia.eocvsim.gui.component.PopupX
import com.github.serivesmejia.eocvsim.output.RecordingManager
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.util.FileFilters
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.workspace.WorkspaceManager
import org.deltacv.eocvsim.plugin.api.PipelineManagerApi
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.io.File
import javax.swing.Box
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.JToggleButton
import javax.swing.SwingUtilities
import javax.swing.filechooser.FileFilter

class PipelineSelectorButtonsPanel : JPanel(GridBagLayout()), KoinComponent {

    private val pipelineManager: PipelineManager by inject()
    private val recordingManager: RecordingManager by inject()
    private val workspaceManager: WorkspaceManager by inject()
    private val onMainUpdate: EventHandler by inject(named("onMainLoop"))

    private val dialogFactory: DialogFactory by inject()
    private val visualizer: Visualizer by inject()

    val pipelinePauseBtt  = JToggleButton("Pause")
    val pipelineRecordBtt = JToggleButton("Record")

    val pipelineWorkspaceBtt = JButton("Project")
    val pipelineActionBtt = JButton().apply { isVisible = false }

    val workspaceButtonsPanel = JPanel(GridBagLayout())
    val pipelineCompileBtt = JButton("Build Java Files")

    private var lastWorkspacePopup: PopupX? = null
    private var currentPipelineAction: PipelineManagerApi.PipelineActionDescriptor? = null

    init {
        pipelinePauseBtt.addActionListener {
            onMainUpdate.once { pipelineManager.setPaused(pipelinePauseBtt.isSelected) }
        }

        pipelinePauseBtt.addChangeListener {
            pipelinePauseBtt.text = if (pipelinePauseBtt.isSelected) "Resume" else "Pause"
        }

        add(pipelinePauseBtt, GridBagConstraints().apply {
            insets = Insets(0, 0, 0, 5)
        })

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

        add(pipelineRecordBtt, GridBagConstraints().apply { gridx = 1 })

        pipelineWorkspaceBtt.addActionListener {
            val workspaceLocation = pipelineWorkspaceBtt.locationOnScreen
            pipelineCompileBtt.isEnabled =
                workspaceManager.workspaceConfig.javaCompilationEnabled &&
                    !pipelineManager.compiledPipelineManager.isBuildRunning

            val window = SwingUtilities.getWindowAncestor(this)
            val popup = PopupX(window, workspaceButtonsPanel, workspaceLocation.x, workspaceLocation.y)

            popup.onShow {
                popup.setLocation(
                    popup.window.location.x - workspaceButtonsPanel.width / 5,
                    popup.window.location.y
                )
            }

            lastWorkspacePopup?.hide()
            lastWorkspacePopup = popup
            popup.show()
        }
        add(pipelineWorkspaceBtt, GridBagConstraints().apply {
            gridwidth = 2
            gridy = 1

            insets = Insets(5, 0, 0, 0)
            weightx = 1.0

            fill = GridBagConstraints.HORIZONTAL
            anchor = GridBagConstraints.CENTER
        })

        pipelineActionBtt.addActionListener {
            currentPipelineAction?.onAction?.invoke()
        }
        add(pipelineActionBtt, GridBagConstraints().apply {
            gridwidth = 2
            gridy = 2

            insets = Insets(4, 0, 0, 0)
            weightx = 1.0

            fill = GridBagConstraints.HORIZONTAL
            anchor = GridBagConstraints.CENTER
        })

        // PROJECT BUTTONS POPUP
        val selectWorkspBtt = JButton("New / Open Project...")
        selectWorkspBtt.addActionListener {
            lastWorkspacePopup?.hide()
            dialogFactory.createWorkspace()
        }
        workspaceButtonsPanel.add(selectWorkspBtt, GridBagConstraints().apply {
            gridx = 0
            gridy = 0
        })

        workspaceButtonsPanel.add(Box.createHorizontalStrut(5), GridBagConstraints().apply {
            gridx = 1
            gridy = 0
        })

        pipelineCompileBtt.addActionListener {
            if (workspaceManager.workspaceConfig.javaCompilationEnabled) {
                pipelineManager.compiledPipelineManager.asyncBuild()
            }
        }
        workspaceButtonsPanel.add(pipelineCompileBtt, GridBagConstraints().apply {
            gridx = 2
            gridy = 0
        })

        val outputBtt = JButton("Pipeline Output")
        outputBtt.addActionListener { dialogFactory.createPipelineOutput() }

        workspaceButtonsPanel.add(outputBtt, GridBagConstraints().apply {
            gridy = 1
            weightx = 1.0
            gridwidth = 3

            fill = GridBagConstraints.HORIZONTAL
            anchor = GridBagConstraints.CENTER

            insets = Insets(3, 0, 0, 0)
        })
    }

    fun updateContextualAction(action: PipelineManagerApi.PipelineActionDescriptor?) {
        currentPipelineAction = action
        if (action == null) {
            pipelineActionBtt.isVisible = false
            pipelineActionBtt.toolTipText = null
        } else {
            pipelineActionBtt.text = action.label
            pipelineActionBtt.icon = action.icon
            pipelineActionBtt.toolTipText = action.tooltip
            pipelineActionBtt.isVisible = true
        }
        revalidate()
        repaint()
    }

}
