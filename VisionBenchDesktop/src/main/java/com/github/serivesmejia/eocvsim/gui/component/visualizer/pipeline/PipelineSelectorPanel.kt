/*
 * Copyright (c) 2021 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui.component.visualizer.pipeline

import com.github.serivesmejia.eocvsim.gui.Visualizer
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
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Point
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.DefaultListModel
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

    var allowPipelineSwitching = false

    private var beforeSelectedPipeline = -1

    var isActive = false
        internal set

    init {
        layout = GridBagLayout()

        pipelineSelectorLabel.font = pipelineSelectorLabel.font.deriveFont(20.0f)
        pipelineSelectorLabel.horizontalAlignment = JLabel.CENTER

        pipelineSelector.cellRenderer = PipelineListIconRenderer(pipelineManager) { indexMap }
        pipelineSelector.selectionMode = ListSelectionModel.SINGLE_SELECTION

        pipelineSelectorScroll.setViewportView(pipelineSelector)
        pipelineSelectorScroll.verticalScrollBarPolicy = JScrollPane.VERTICAL_SCROLLBAR_ALWAYS
        pipelineSelectorScroll.horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED

        add(pipelineSelectorScroll, GridBagConstraints().apply {
            gridy = 0

            weightx = 0.5
            weighty = 1.0
            fill = GridBagConstraints.BOTH

            ipadx = 120
            ipady = 20
        })

        add(buttonsPanel, GridBagConstraints().apply {
            gridy = 1
            ipady = 20
        })

        registerListeners()
    }

    private fun registerListeners() {
        pipelineSelector.addListSelectionListener {
            buttonsPanel.updateContextualAction(actionForListIndex(pipelineSelector.selectedIndex))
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
                        addActionListener { action.onAction() }
                    }
                    popup.add(item)
                    popup.show(pipelineSelector, e.x, e.y)
                    return
                }

                if (!SwingUtilities.isLeftMouseButton(e)) return

                if (e.clickCount == 2) {
                    if (listIndex != -1) {
                        actionForListIndex(listIndex)?.onAction?.invoke()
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
                    buttonsPanel.updateContextualAction(actionForListIndex(listIndex))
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

        buttonsPanel.updateContextualAction(actionForListIndex(pipelineSelector.selectedIndex))
        revalAndRepaint()
    }

    fun revalAndRepaint() {
        pipelineSelector.revalidate()
        pipelineSelector.repaint()
        pipelineSelectorScroll.revalidate()
        pipelineSelectorScroll.repaint()
    }

}
