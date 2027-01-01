/*
 * Copyright (c) 2021 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui.component.visualizer.pipeline

import com.github.serivesmejia.eocvsim.gui.Visualizer
import com.github.serivesmejia.eocvsim.gui.component.visualizer.executePipelineActionWithSwingUi
import com.github.serivesmejia.eocvsim.gui.util.icon.PipelineListIconRenderer
import com.github.serivesmejia.eocvsim.gui.util.icon.SwingApiIcons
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
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.awt.Point
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.DefaultListModel
import javax.swing.JTextField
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

    private var suppressSelectionEvents = false
    private var beforeSelectedPipelineData: PipelineData? = null
    private val pipelineDataMap = mutableMapOf<Int, PipelineData>()

    var selectedIndex: Int
        get() = indexMap[pipelineSelector.selectedIndex] ?: -1
        set(value) {
            SwingUtilities.invokeLater {
                suppressSelectionEvents = true
                try {
                    val currentData = pipelineManager.pipelines.getOrNull(value)
                    val row = if (currentData != null) {
                        pipelineDataMap.entries.find {
                            it.value === currentData || (it.value.clazz == currentData.clazz && it.value.source == currentData.source)
                        }?.key ?: -1
                    } else {
                        indexMap.entries.find { it.value == value }?.key ?: -1
                    }
                    pipelineSelector.selectedIndex = row
                    beforeSelectedPipeline = if (row >= 0) value else -1
                    beforeSelectedPipelineData = if (row >= 0) pipelineDataMap[row] else null
                    updateContextualAction(actionForListIndex(row))
                } finally {
                    suppressSelectionEvents = false
                }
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

    private val filterField = JTextField().apply {
        putClientProperty("JTextField.placeholderText", "Filter pipelines...")
        putClientProperty("JTextField.showClearButton", true)
        font = font.deriveFont(12f)
    }

    private val controlLabel = JLabel().apply {
        foreground = Color(252, 211, 77)
        font = font.deriveFont(Font.PLAIN, 11.5f)
    }
    private val unlockControlBtt = JButton("Unlock").apply {
        isFocusPainted = false
        margin = Insets(2, 8, 2, 8)
        font = font.deriveFont(11f)
        putClientProperty("JButton.buttonType", "roundRect")
        addActionListener {
            pipelineManager.releaseControl(invokeCallback = true)
        }
    }
    private val controlBannerPanel = JPanel(BorderLayout(6, 0)).apply {
        isVisible = false
        background = Color(64, 42, 12)
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(Color(180, 120, 28), 1, true),
            BorderFactory.createEmptyBorder(4, 8, 4, 6)
        )
        add(controlLabel, BorderLayout.CENTER)
        add(unlockControlBtt, BorderLayout.EAST)
    }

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

        val topContainer = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            add(headerPanel)
            add(Box.createVerticalStrut(4))
            add(filterField)
            add(Box.createVerticalStrut(4))
            add(controlBannerPanel)
        }

        add(topContainer, GridBagConstraints().apply {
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
            pipelineActionBtt.icon = SwingApiIcons.resolve(action.apiIcon) ?: action.icon
            pipelineActionBtt.toolTipText = action.tooltip
            pipelineActionBtt.isVisible = true
        }
        headerPanel.revalidate()
        headerPanel.repaint()
    }

    private fun registerListeners() {
        filterField.document.addDocumentListener(object : javax.swing.event.DocumentListener {
            override fun insertUpdate(e: javax.swing.event.DocumentEvent?) = updatePipelinesList()
            override fun removeUpdate(e: javax.swing.event.DocumentEvent?) = updatePipelinesList()
            override fun changedUpdate(e: javax.swing.event.DocumentEvent?) = updatePipelinesList()
        })

        pipelineSelector.addListSelectionListener { e ->
            if (e.valueIsAdjusting) return@addListSelectionListener
            val listIndex = pipelineSelector.selectedIndex
            updateContextualAction(actionForListIndex(listIndex))

            if (suppressSelectionEvents) return@addListSelectionListener
            if (!isActive || !allowPipelineSwitching || pipelineManager.activeControlInfo != null) return@addListSelectionListener

            if (listIndex != -1) {
                val selectedData = pipelineDataMap[listIndex] ?: return@addListSelectionListener
                val sameAsBefore = beforeSelectedPipelineData?.let {
                    it === selectedData || (it.clazz == selectedData.clazz && it.source == selectedData.source)
                } ?: false

                if (!sameAsBefore) {
                    val requestSwitchToData = {
                        pipelineManager.onUpdate.once {
                            val liveIdx = pipelineManager.pipelines.indexOfFirst {
                                it === selectedData || (it.clazz == selectedData.clazz && it.source == selectedData.source)
                            }
                            if (liveIdx >= 0) {
                                pipelineManager.changePipeline(liveIdx)
                            }
                        }
                    }

                    if (!pipelineManager.paused) {
                        requestSwitchToData()
                        beforeSelectedPipelineData = selectedData
                        beforeSelectedPipeline = indexMap[listIndex] ?: -1
                    } else if (pipelineManager.pauseReason !== PipelineManager.PauseReason.IMAGE_ONE_ANALYSIS) {
                        this@PipelineSelectorPanel.selectedIndex = beforeSelectedPipeline
                    } else {
                        pipelineManager.requestSetPaused(false)
                        requestSwitchToData()
                        beforeSelectedPipelineData = selectedData
                        beforeSelectedPipeline = indexMap[listIndex] ?: -1
                    }
                }
            }
        }

        pipelineSelector.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                val listIndex = indexAtPoint(e.point)

                if (SwingUtilities.isRightMouseButton(e)) {
                    if (listIndex == -1) return
                    pipelineSelector.selectedIndex = listIndex
                    val action = actionForListIndex(listIndex) ?: return

                    val popup = JPopupMenu()
                    val resolvedIcon = SwingApiIcons.resolve(action.apiIcon) ?: action.icon
                    val item = JMenuItem(action.label, resolvedIcon).apply {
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

        pipelineManager.onPipelineControlChange {
            SwingUtilities.invokeLater { updatePipelineControlBanner() }
        }
        updatePipelineControlBanner()
    }

    private fun updatePipelineControlBanner() {
        val control = pipelineManager.activeControlInfo
        if (control == null) {
            controlBannerPanel.isVisible = false
            pipelineSelector.isEnabled = true
        } else {
            controlLabel.text = "Locked by ${control.ownerLabel}"
            controlLabel.toolTipText = "${control.ownerLabel}: ${control.reason}"
            unlockControlBtt.isVisible = control.canRelease
            controlBannerPanel.isVisible = true
            pipelineSelector.isEnabled = false
        }
        revalidate()
        repaint()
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
        val data = pipelineDataMap[listIndex] ?: return null
        return pipelineManager.getPipelineAction(data.clazz)
    }

    fun updatePipelinesList() = SwingUtilities.invokeLater {
        val listModel = DefaultListModel<String>()
        var selectorIndex = 0

        indexMap.clear()
        pipelineDataMap.clear()

        pipelinesData = pipelineManager.pipelines.toArray(arrayOf<PipelineData>())

        val query = filterField.text.trim().lowercase()
        for ((managerIndex, pipeline) in pipelineManager.pipelines.withIndex()) {
            if (!ReflectUtil.hasSuperclass(pipeline.clazz, OpMode::class.java) && !pipeline.hidden) {
                val name = pipeline.clazz.simpleName
                if (query.isEmpty() || name.lowercase().contains(query)) {
                    listModel.addElement(name)
                    indexMap[selectorIndex] = managerIndex
                    pipelineDataMap[selectorIndex] = pipeline
                    selectorIndex++
                }
            }
        }

        pipelineSelector.fixedCellWidth = 240
        suppressSelectionEvents = true
        try {
            pipelineSelector.model = listModel
            val currentData = pipelineManager.currentPipelineData
            val currentMgrIdx = pipelineManager.currentPipelineIndex
            val restoredRow = if (currentData != null) {
                pipelineDataMap.entries.find {
                    it.value === currentData || (it.value.clazz == currentData.clazz && it.value.source == currentData.source)
                }?.key ?: -1
            } else {
                indexMap.entries.find { it.value == currentMgrIdx }?.key ?: -1
            }
            pipelineSelector.selectedIndex = restoredRow
            beforeSelectedPipeline = if (restoredRow >= 0) (indexMap[restoredRow] ?: -1) else -1
            beforeSelectedPipelineData = if (restoredRow >= 0) pipelineDataMap[restoredRow] else null
            updateContextualAction(actionForListIndex(restoredRow))
        } finally {
            suppressSelectionEvents = false
        }
        revalAndRepaint()
    }

    fun revalAndRepaint() {
        pipelineSelector.revalidate()
        pipelineSelector.repaint()
        pipelineSelectorScroll.revalidate()
        pipelineSelectorScroll.repaint()
    }

}
