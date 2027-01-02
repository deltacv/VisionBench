/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui.component.visualizer.pipeline

import com.github.serivesmejia.eocvsim.gui.DialogFactory
import com.github.serivesmejia.eocvsim.gui.EOCVSimIconLibrary
import com.github.serivesmejia.eocvsim.gui.util.icon.SourcesListIconRenderer
import com.github.serivesmejia.eocvsim.input.InputSourceManager
import com.github.serivesmejia.eocvsim.input.SourceType
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.util.extension.clipUpperZero
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.awt.event.MouseAdapter
import javax.swing.*

class SourceSelectorPanel : JPanel(), KoinComponent {

    private val inputSourceManager: InputSourceManager by inject()
    private val pipelineManager: PipelineManager by inject()
    private val onMainUpdate: EventHandler by inject(named("onMainLoop"))
    private val dialogFactory: DialogFactory by inject()

    val sourceSelector = JList<String>()
    val sourceSelectorScroll = JScrollPane()
    var sourceSelectorButtonsContainer = JPanel()
    val sourceSelectorCreateBtt = JButton("Create").apply {
        isFocusPainted = false
        margin = Insets(2, 8, 2, 8)
        font = font.deriveFont(11.5f)
        putClientProperty("JButton.buttonType", "roundRect")
    }
    val sourceSelectorDeleteBtt = JButton("Delete").apply {
        isFocusPainted = false
        margin = Insets(2, 8, 2, 8)
        font = font.deriveFont(11.5f)
        putClientProperty("JButton.buttonType", "roundRect")
    }

    val sourceSelectorLabel = JLabel("Sources")

    private val headerPanel = JPanel(BorderLayout(6, 0)).apply {
        preferredSize = Dimension(0, 26)
        minimumSize = Dimension(0, 26)
    }

    private val selectorBox: CollapsibleSelectorBox = CollapsibleSelectorBox(
        placeholder = "Search sources...",
        emptyText = "No source selected",
        listBody = sourceSelectorScroll,
        onFilterRefresh = { updateSourcesList() },
        activeNameProvider = { activeSourceName() ?: "" }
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

    private var beforeSelectedSource = ""
    private var beforeSelectedSourceIndex = 0

    var allowSourceSwitching = false

    init {
        layout = GridBagLayout()

        sourceSelectorLabel.font = sourceSelectorLabel.font.deriveFont(Font.BOLD, 12.5f)
        sourceSelectorLabel.horizontalAlignment = JLabel.LEFT
        headerPanel.add(sourceSelectorLabel, BorderLayout.WEST)

        sourceSelectorCreateBtt.addActionListener {
            dialogFactory.createSourceExDialog()
        }

        sourceSelectorButtonsContainer = JPanel(FlowLayout(FlowLayout.RIGHT, 4, 0)).apply {
            isOpaque = false
            add(sourceSelectorDeleteBtt)
            add(sourceSelectorCreateBtt)
        }
        sourceSelectorDeleteBtt.isEnabled = false
        headerPanel.add(sourceSelectorButtonsContainer, BorderLayout.EAST)

        add(headerPanel, GridBagConstraints().apply {
            gridx = 0
            gridy = 0
            weightx = 1.0
            fill = GridBagConstraints.HORIZONTAL
            insets = Insets(0, 0, 4, 0)
        })

        sourceSelector.selectionMode = ListSelectionModel.SINGLE_SELECTION

        sourceSelectorScroll.setViewportView(sourceSelector)
        sourceSelectorScroll.border = BorderFactory.createEmptyBorder()
        sourceSelectorScroll.verticalScrollBarPolicy = JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED
        sourceSelectorScroll.horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED

        add(selectorBox, GridBagConstraints().apply {
            gridx = 0
            gridy = 1

            weightx = 1.0
            weighty = 1.0
            fill = GridBagConstraints.BOTH
        })

        //different icons
        sourceSelector.cellRenderer = SourcesListIconRenderer(inputSourceManager)

        registerListeners()
    }

    private fun registerListeners() {
        //listener for changing input sources
        sourceSelector.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: java.awt.event.MouseEvent) {
                val index = (e.source as JList<*>).locationToIndex(e.point)

                if (index != -1) {
                    if (allowSourceSwitching) {
                        try {
                            if (sourceSelector.selectedIndex != -1) {
                                val model = sourceSelector.model
                                val source = model.getElementAt(sourceSelector.selectedIndex)

                                //enable or disable source delete button depending if source is default or not
                                sourceSelectorDeleteBtt.isEnabled =
                                    inputSourceManager.sources[source]?.isDefault == false

                                if (source != beforeSelectedSource) {
                                    if (!pipelineManager.paused) {
                                        inputSourceManager.requestSetInputSource(source)
                                        beforeSelectedSource = source
                                        beforeSelectedSourceIndex = sourceSelector.selectedIndex
                                        selectorBox.onItemSelected(source)
                                        syncCollapsedDisplay(source)
                                    } else {
                                        //check if the user requested the pause or if it was due to one shoot analysis when selecting images
                                        if (pipelineManager.pauseReason !== PipelineManager.PauseReason.IMAGE_ONE_ANALYSIS) {
                                            sourceSelector.setSelectedIndex(beforeSelectedSourceIndex)
                                        } else { //handling pausing
                                            pipelineManager.requestSetPaused(false)
                                            inputSourceManager.requestSetInputSource(source)
                                            beforeSelectedSource = source
                                            beforeSelectedSourceIndex = sourceSelector.selectedIndex
                                            selectorBox.onItemSelected(source)
                                            syncCollapsedDisplay(source)
                                        }
                                    }

                                }
                            } else {
                                sourceSelector.setSelectedIndex(1)
                            }
                        } catch (ignored: ArrayIndexOutOfBoundsException) {
                        }
                    }
                }
            }
        })

        // delete selected input source
        sourceSelectorDeleteBtt.addActionListener {
            val index = sourceSelector.selectedIndex
            if (index < 0 || index >= sourceSelector.model.size) return@addActionListener
            val source = sourceSelector.model.getElementAt(index)

            onMainUpdate.once {
                inputSourceManager.deleteInputSource(source)
                updateSourcesList()

                sourceSelector.selectedIndex = (index - 1).clipUpperZero()
            }

        }

        inputSourceManager.onInputSourceRemoved {
            updateSourcesList()
        }

        inputSourceManager.onInputSourceAdded {
            val name = inputSourceManager.lastAddedSourceName
            val dispatchedByUser = inputSourceManager.wasLastSourceAddedByUser

            updateSourcesList()

            SwingUtilities.invokeLater {
                val currentIndex = sourceSelector.selectedIndex

                if (dispatchedByUser) {
                    val index = getIndexOf(name)
                    sourceSelector.selectedIndex = index

                    inputSourceManager.requestSetInputSource(name)
                    selectorBox.onItemSelected(name)
                    syncCollapsedDisplay(name)

                    onMainUpdate.once {
                        pipelineManager.requestSetPaused(false)
                        inputSourceManager.pauseIfImageTwoFrames()
                    }
                } else {
                    sourceSelector.selectedIndex = currentIndex
                }

                allowSourceSwitching = true
            }
        }

    }

    fun updateSourcesList() {
        SwingUtilities.invokeLater {
            val listModel = DefaultListModel<String>()
            val query = selectorBox.activeQuery()
            val allSources = inputSourceManager.sortedInputSources

            sourceSelectorLabel.text = "Sources (${allSources.size})"

            val prevSelected = sourceSelector.selectedValue

            allSources.forEach { source ->
                if (query.isEmpty() || source.name.lowercase().contains(query)) {
                    listModel.addElement(source.name)
                }
            }

            sourceSelector.fixedCellWidth = 240

            sourceSelector.model = listModel
            sourceSelector.revalidate()
            sourceSelectorScroll.revalidate()

            val restoredIdx = if (prevSelected != null) getIndexOf(prevSelected) else -1
            if (restoredIdx >= 0) {
                sourceSelector.selectedIndex = restoredIdx
            } else if (listModel.size > 0) {
                sourceSelector.selectedIndex = 0
            }

            syncCollapsedDisplay(activeSourceName())
        }
    }

    private fun activeSourceName(): String? {
        return inputSourceManager.currentInputSource?.name
            ?: sourceSelector.selectedValue
            ?: beforeSelectedSource.takeIf { it.isNotBlank() }
    }

    private fun sourceIconFor(name: String?): Icon? {
        if (name.isNullOrBlank()) return null
        return when (inputSourceManager.getSourceType(name)) {
            SourceType.IMAGE -> EOCVSimIconLibrary.icoImg.resized(15, 15)
            SourceType.CAMERA -> EOCVSimIconLibrary.icoCam.resized(15, 15)
            SourceType.VIDEO -> EOCVSimIconLibrary.icoVid.resized(15, 15)
            SourceType.HTTP -> EOCVSimIconLibrary.icoStream.resized(15, 15)
            else -> null
        }
    }

    private fun syncCollapsedDisplay(name: String?) {
        selectorBox.syncActiveDisplay(name, sourceIconFor(name))
        sourceSelectorDeleteBtt.isEnabled = !name.isNullOrBlank() && inputSourceManager.sources[name]?.isDefault == false
    }

    fun getIndexOf(name: String): Int {
        for (i in 0 until sourceSelector.model.size) {
            if (sourceSelector.model.getElementAt(i) == name)
                return i
        }

        return 0
    }

}
