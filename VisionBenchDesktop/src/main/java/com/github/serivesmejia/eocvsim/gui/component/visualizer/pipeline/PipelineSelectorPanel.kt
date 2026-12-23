/*
 * Copyright (c) 2021 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui.component.visualizer.pipeline

import com.github.serivesmejia.eocvsim.gui.Visualizer
import com.github.serivesmejia.eocvsim.gui.component.visualizer.executePipelineActionWithSwingUi
import com.github.serivesmejia.eocvsim.gui.util.icon.PipelineListIconRenderer
import com.github.serivesmejia.eocvsim.pipeline.PipelineData
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.util.ReflectUtil
import com.github.serivesmejia.eocvsim.util.event.EventListener
import com.qualcomm.robotcore.eventloop.opmode.OpMode
import com.qualcomm.robotcore.util.Range
import org.deltacv.eocvsim.plugin.api.PipelineManagerApi
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.awt.Point
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JScrollPane
import javax.swing.ListSelectionModel
import javax.swing.SwingUtilities

class PipelineSelectorPanel : JPanel(), KoinComponent {

    private val pipelineManager: PipelineManager by inject()
    private val visualizer: Visualizer by inject()

    var selectedIndex: Int
        get() = indexMap[pipelineSelector.selectedIndex] ?: -1
        set(value) {
            SwingUtilities.invokeLater {
                pipelineSelector.selectedIndex = indexMap.entries.find { it.value == value }?.key ?: -1
            }
        }

    private var pipelinesData = arrayOf<PipelineData>()

    val pipelineSelector = JList<String>()
    val pipelineSelectorScroll = JScrollPane()

    val pipelineSelectorLabel = JLabel("Pipelines")

    // <opModeSelector index, PipelineManager index>
    private val indexMap = mutableMapOf<Int, Int>()

    val buttonsPanel = PipelineSelectorButtonsPanel()

    private val headerPanel = JPanel(BorderLayout(6, 0)).apply {
        preferredSize = Dimension(0, 26)
        minimumSize = Dimension(0, 26)
    }
    val pipelineActionBtt = JButton().apply {
        isVisible = false
        isFocusPainted = false
        margin = Insets(2, 8, 2, 8)
        font = font.deriveFont(11.5f)
        putClientProperty("JButton.buttonType", "roundRect")
    }
    private var currentPipelineAction: PipelineManagerApi.PipelineActionDescriptor? = null

    var allowPipelineSwitching = false

    private var beforeSelectedPipeline = -1

    var isActive = false
        internal set

    init {
        layout = GridBagLayout()

        pipelineSelectorLabel.font = pipelineSelectorLabel.font.deriveFont(Font.BOLD, 12.5f)
        pipelineSelectorLabel.horizontalAlignment = JLabel.LEFT

        pipelineActionBtt.addActionListener {
            val action = currentPipelineAction ?: return@addActionListener
            executePipelineActionWithSwingUi(this, action)
        }
        headerPanel.add(pipelineSelectorLabel, BorderLayout.WEST)
        headerPanel.add(pipelineActionBtt, BorderLayout.EAST)

        add(headerPanel, GridBagConstraints().apply {
            gridx = 0
            gridy = 0
            weightx = 1.0
            fill = GridBagConstraints.HORIZONTAL
            insets = Insets(0, 0, 4, 0)
        })

        pipelineSelector.cellRenderer = PipelineListIconRenderer(pipelineManager) { indexMap }
        pipelineSelector.selectionMode = ListSelectionModel.SINGLE_SELECTION

        pipelineSelectorScroll.setViewportView(pipelineSelector)
        pipelineSelectorScroll.verticalScrollBarPolicy = JScrollPane.VERTICAL_SCROLLBAR_ALWAYS
        pipelineSelectorScroll.horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED

        add(pipelineSelectorScroll, GridBagConstraints().apply {
            gridx = 0
            gridy = 1

            weightx = 1.0
            weighty = 1.0
            fill = GridBagConstraints.BOTH

            ipadx = 120
            ipady = 20
        })

        add(buttonsPanel, GridBagConstraints().apply {
            gridx = 0
            gridy = 2
            weightx = 1.0
            fill = GridBagConstraints.HORIZONTAL
            insets = Insets(6, 0, 0, 0)
        })

        registerListeners()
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
        headerPanel.revalidate()
        headerPanel.repaint()
    }

    private fun registerListeners() {
        pipelineSelector.addListSelectionListener {
            updateContextualAction(actionForListIndex(pipelineSelector.selectedIndex))
        }

        pipelineSelector.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                val listIndex = indexAtPoint(e.point)

                if (SwingUtilities.isRightMouseButton(e)) {
                    if (listIndex == -1) return
                    pipelineSelector.selectedIndex = listIndex
                    val action = actionForListIndex(listIndex) ?: return

                    val popup = JPopupMenu()
                    val item = JMenuItem(action.label, action.icon).apply {
                        toolTipText = action.tooltip
                        addActionListener { executePipelineActionWithSwingUi(this@PipelineSelectorPanel, action) }
                    }
                    popup.add(item)
                    popup.show(pipelineSelector, e.x, e.y)
                    return
                }

                if (!SwingUtilities.isLeftMouseButton(e)) return

                if (e.clickCount == 2) {
                    if (listIndex != -1) {
                        actionForListIndex(listIndex)?.let {
                            executePipelineActionWithSwingUi(this@PipelineSelectorPanel, it)
                        }
                    }
                    return
                }

                if (e.clickCount != 1) return
                if (!isActive || !allowPipelineSwitching) return

                if (listIndex != -1) {
                    val pipeline = indexMap[listIndex] ?: return

                    if (pipeline != beforeSelectedPipeline) {
                        if (!pipelineManager.paused) {
                            pipelineManager.requestChangePipeline(pipeline)
                            beforeSelectedPipeline = pipeline
                        } else {
                            if (pipelineManager.pauseReason !== PipelineManager.PauseReason.IMAGE_ONE_ANALYSIS) {
                                pipelineSelector.setSelectedIndex(beforeSelectedPipeline)
                            } else {
                                pipelineManager.requestSetPaused(false)
                                pipelineManager.requestChangePipeline(pipeline)
                                beforeSelectedPipeline = pipeline
                            }
                        }
                    }
                    updateContextualAction(actionForListIndex(listIndex))
                } else if (pipelineSelector.model.size > 0) {
                    pipelineSelector.setSelectedIndex(0)
                }
            }
        })

        pipelineManager.onPipelineChange {
            selectedIndex = pipelineManager.currentPipelineIndex
        }

        pipelineManager.onPipelineListRefresh {
            updatePipelinesList()
        }

        pipelineManager.onExternalSwitchingEnable {
            allowPipelineSwitching = true
        }
        pipelineManager.onExternalSwitchingDisable {
            allowPipelineSwitching = false
        }

        val pauseListener: EventListener = {
            visualizer.pipelineSelectorPanel.buttonsPanel.pipelinePauseBtt.isSelected =
                pipelineManager.paused
        }

        pipelineManager.onPause(pauseListener)
        pipelineManager.onResume(pauseListener)
    }

    private fun indexAtPoint(point: Point): Int {
        if (pipelineSelector.model.size == 0) return -1
        val index = pipelineSelector.locationToIndex(point)
        if (index < 0) return -1
        val bounds = pipelineSelector.getCellBounds(index, index) ?: return -1
        return if (bounds.contains(point)) index else -1
    }

    private fun actionForListIndex(listIndex: Int): PipelineManagerApi.PipelineActionDescriptor? {
        if (listIndex < 0) return null
        val managerIdx = indexMap[listIndex] ?: return null
        val data = pipelineManager.pipelines.getOrNull(managerIdx) ?: return null
        return pipelineManager.getPipelineAction(data.clazz)
    }

    fun updatePipelinesList() = SwingUtilities.invokeLater {
        val listModel = DefaultListModel<String>()
        var selectorIndex = Range.clip(listModel.size() - 1, 0, Int.MAX_VALUE)

        indexMap.clear()

        pipelinesData = pipelineManager.pipelines.toArray(arrayOf<PipelineData>())

        for ((managerIndex, pipeline) in pipelineManager.pipelines.withIndex()) {
            if (!ReflectUtil.hasSuperclass(pipeline.clazz, OpMode::class.java) && !pipeline.hidden) {
                listModel.addElement(pipeline.clazz.simpleName)
                indexMap[selectorIndex] = managerIndex

                selectorIndex++
            }
        }

        pipelineSelector.fixedCellWidth = 240
        pipelineSelector.model = listModel

        updateContextualAction(actionForListIndex(pipelineSelector.selectedIndex))
        revalAndRepaint()
    }

    fun revalAndRepaint() {
        pipelineSelector.revalidate()
        pipelineSelector.repaint()
        pipelineSelectorScroll.revalidate()
        pipelineSelectorScroll.repaint()
    }

}
