/*
 * Copyright (c) 2021 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui.component.visualizer.pipeline

import com.github.serivesmejia.eocvsim.gui.EOCVSimIconLibrary
import com.github.serivesmejia.eocvsim.gui.Visualizer
import com.github.serivesmejia.eocvsim.gui.component.visualizer.executePipelineActionWithSwingUi
import com.github.serivesmejia.eocvsim.gui.util.icon.PipelineListIconRenderer
import com.github.serivesmejia.eocvsim.gui.util.icon.SwingApiIcons
import com.github.serivesmejia.eocvsim.pipeline.PipelineData
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.pipeline.PipelineSource
import com.github.serivesmejia.eocvsim.util.ReflectUtil
import com.github.serivesmejia.eocvsim.util.event.EventListener
import com.qualcomm.robotcore.eventloop.opmode.OpMode
import org.deltacv.eocvsim.plugin.api.PipelineManagerApi
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.awt.Point
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.BorderFactory
import javax.swing.DefaultListModel
import javax.swing.Icon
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
                    beforeSelectedPipelineData = if (row >= 0) pipelineDataMap[row] else currentData
                    updateContextualAction(actionForListIndex(row))
                    syncCollapsedDisplay(beforeSelectedPipelineData)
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
    private var disambiguationPrefixes: Map<Int, String> = emptyMap()
    private var hoveredRow = -1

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
            BorderFactory.createMatteBorder(0, 0, 1, 0, Color(180, 120, 28)),
            BorderFactory.createEmptyBorder(4, 8, 4, 6)
        )
        add(controlLabel, BorderLayout.CENTER)
        add(unlockControlBtt, BorderLayout.EAST)
    }

    private val selectorBox: CollapsibleSelectorBox = CollapsibleSelectorBox(
        placeholder = "Search pipelines...",
        emptyText = "No pipeline selected",
        listBody = pipelineSelectorScroll,
        topBanner = controlBannerPanel,
        onFilterRefresh = { updatePipelinesList() },
        activeNameProvider = { activePipelineName() ?: "" }
    )

    var isExpanded: Boolean
        get() = selectorBox.isExpanded
        set(value) {
            selectorBox.isExpanded = value
        }

    var onExpandedChange: ((Boolean) -> Unit)?
        get() = selectorBox.onExpandedChange
        set(value) {
            selectorBox.onExpandedChange = value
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
        val headerActions = JPanel(FlowLayout(FlowLayout.RIGHT, 4, 0)).apply {
            isOpaque = false
            add(pipelineActionBtt)
            add(buttonsPanel)
        }
        headerPanel.add(headerActions, BorderLayout.EAST)

        add(headerPanel, GridBagConstraints().apply {
            gridx = 0
            gridy = 0
            weightx = 1.0
            fill = GridBagConstraints.HORIZONTAL
            insets = Insets(0, 0, 4, 0)
        })

        pipelineSelector.cellRenderer = PipelineListIconRenderer(
            pipelineManager,
            { indexMap },
            { disambiguationPrefixes },
            { hoveredRow }
        )
        pipelineSelector.selectionMode = ListSelectionModel.SINGLE_SELECTION

        pipelineSelectorScroll.setViewportView(pipelineSelector)
        pipelineSelectorScroll.border = BorderFactory.createEmptyBorder()
        pipelineSelectorScroll.verticalScrollBarPolicy = JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED
        pipelineSelectorScroll.horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED

        add(selectorBox, GridBagConstraints().apply {
            gridx = 0
            gridy = 1

            weightx = 1.0
            weighty = 1.0
            fill = GridBagConstraints.BOTH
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
                        selectorBox.onItemSelected(selectedData.clazz.simpleName)
                        syncCollapsedDisplay(selectedData)
                    } else if (pipelineManager.pauseReason !== PipelineManager.PauseReason.IMAGE_ONE_ANALYSIS) {
                        this@PipelineSelectorPanel.selectedIndex = beforeSelectedPipeline
                    } else {
                        pipelineManager.requestSetPaused(false)
                        requestSwitchToData()
                        beforeSelectedPipelineData = selectedData
                        beforeSelectedPipeline = indexMap[listIndex] ?: -1
                        selectorBox.onItemSelected(selectedData.clazz.simpleName)
                        syncCollapsedDisplay(selectedData)
                    }
                }
            }
        }

        pipelineSelector.addMouseMotionListener(object : java.awt.event.MouseMotionAdapter() {
            override fun mouseMoved(e: MouseEvent) {
                val idx = indexAtPoint(e.point)
                if (idx != hoveredRow) {
                    hoveredRow = idx
                    pipelineSelector.repaint()
                }
                val action = actionForListIndex(idx)
                val onActionZone = action != null && e.x >= pipelineSelector.width - 28
                pipelineSelector.cursor = if (onActionZone) {
                    Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                } else {
                    Cursor.getDefaultCursor()
                }
            }
        })

        pipelineSelector.addMouseListener(object : MouseAdapter() {
            override fun mouseExited(e: MouseEvent) {
                if (hoveredRow != -1) {
                    hoveredRow = -1
                    pipelineSelector.cursor = Cursor.getDefaultCursor()
                    pipelineSelector.repaint()
                }
            }

            override fun mouseClicked(e: MouseEvent) {
                val listIndex = indexAtPoint(e.point)

                if (SwingUtilities.isLeftMouseButton(e) && listIndex != -1 && e.x >= pipelineSelector.width - 28) {
                    val action = actionForListIndex(listIndex)
                    if (action != null) {
                        e.consume()
                        executePipelineActionWithSwingUi(this@PipelineSelectorPanel, action)
                        return
                    }
                }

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
            selectorBox.isLocked = false
        } else {
            controlLabel.text = "Locked by ${control.ownerLabel}"
            controlLabel.toolTipText = "${control.ownerLabel}: ${control.reason}"
            unlockControlBtt.isVisible = control.canRelease
            controlBannerPanel.isVisible = true
            pipelineSelector.isEnabled = false
            selectorBox.isLocked = true
        }
        syncCollapsedDisplay(pipelineManager.currentPipelineData ?: beforeSelectedPipelineData)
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

    fun updatePipelinesList() {
        SwingUtilities.invokeLater {
        val listModel = DefaultListModel<String>()
        var selectorIndex = 0

        indexMap.clear()
        pipelineDataMap.clear()

        val snapshot = pipelineManager.pipelines.toArray(arrayOf<PipelineData>())
        pipelinesData = snapshot

        val visibleEntries = mutableListOf<PipelineNameDisambiguator.Entry>()
        for ((managerIndex, pipeline) in snapshot.withIndex()) {
            if (!ReflectUtil.hasSuperclass(pipeline.clazz, OpMode::class.java) && !pipeline.hidden) {
                visibleEntries.add(
                    PipelineNameDisambiguator.Entry(
                        key = managerIndex,
                        name = pipeline.clazz.simpleName,
                        fullName = pipeline.clazz.name
                    )
                )
            }
        }
        disambiguationPrefixes = PipelineNameDisambiguator.computePrefixes(visibleEntries)

        val query = selectorBox.activeQuery()
        var totalVisible = 0
        for ((managerIndex, pipeline) in snapshot.withIndex()) {
            if (!ReflectUtil.hasSuperclass(pipeline.clazz, OpMode::class.java) && !pipeline.hidden) {
                totalVisible++
                val name = pipeline.clazz.simpleName
                val fullName = pipeline.clazz.name
                if (query.isEmpty() || name.lowercase().contains(query) || fullName.lowercase().contains(query)) {
                    listModel.addElement(name)
                    indexMap[selectorIndex] = managerIndex
                    pipelineDataMap[selectorIndex] = pipeline
                    selectorIndex++
                }
            }
        }

        pipelineSelectorLabel.text = "Pipelines ($totalVisible)"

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
            beforeSelectedPipelineData = if (restoredRow >= 0) pipelineDataMap[restoredRow] else currentData
            updateContextualAction(actionForListIndex(restoredRow))
            syncCollapsedDisplay(beforeSelectedPipelineData)
        } finally {
            suppressSelectionEvents = false
        }
        revalAndRepaint()
        }
    }

    private fun activePipelineName(): String? {
        val data = pipelineManager.currentPipelineData ?: beforeSelectedPipelineData
        return data?.clazz?.simpleName ?: pipelineManager.activeControlInfo?.reason
    }

    private fun pipelineIconFor(data: PipelineData?): Icon? {
        if (data == null) return null
        val action = pipelineManager.getPipelineAction(data.clazz)
        return SwingApiIcons.resolve(action?.apiIcon, 15)
            ?: action?.icon
            ?: when (data.source) {
                PipelineSource.COMPILED_ON_RUNTIME, PipelineSource.PLUGIN ->
                    EOCVSimIconLibrary.icoGears.resized(15, 15)
                else ->
                    EOCVSimIconLibrary.icoHammer.resized(15, 15)
            }
    }

    private fun syncCollapsedDisplay(data: PipelineData?) {
        val simpleName = data?.clazz?.simpleName ?: pipelineManager.activeControlInfo?.reason
        val fullName = data?.clazz?.name ?: pipelineManager.activeControlInfo?.reason
        val mgrIdx = if (data != null) pipelineManager.pipelines.indexOf(data) else -1
        val prefix = if (mgrIdx >= 0) disambiguationPrefixes[mgrIdx].orEmpty() else ""
        val htmlDisplay = if (prefix.isNotEmpty() && !simpleName.isNullOrBlank()) {
            val escPrefix = prefix.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            val escName = simpleName.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            "<html><span style='color:#8e9297'>$escPrefix</span>$escName</html>"
        } else {
            null
        }
        selectorBox.syncActiveDisplay(simpleName, pipelineIconFor(data), tooltip = fullName, htmlDisplay = htmlDisplay)
    }

    fun revalAndRepaint() {
        pipelineSelector.revalidate()
        pipelineSelector.repaint()
        pipelineSelectorScroll.revalidate()
        pipelineSelectorScroll.repaint()
    }

}
