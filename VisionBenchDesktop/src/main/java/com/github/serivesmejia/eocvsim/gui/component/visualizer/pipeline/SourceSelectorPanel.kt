/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui.component.visualizer.pipeline

import com.github.serivesmejia.eocvsim.gui.DialogFactory
import com.github.serivesmejia.eocvsim.gui.util.icon.SourcesListIconRenderer
import com.github.serivesmejia.eocvsim.input.InputSourceManager
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.util.extension.clipUpperZero
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.GridLayout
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
    val sourceSelectorCreateBtt = JButton("Create")
    val sourceSelectorDeleteBtt = JButton("Delete")

    val sourceSelectorLabel = JLabel("Sources")

    private val filterField = JTextField().apply {
        putClientProperty("JTextField.placeholderText", "Filter sources...")
        putClientProperty("JTextField.showClearButton", true)
        font = font.deriveFont(12f)
    }

    private val headerPanel = JPanel(BorderLayout()).apply {
        preferredSize = Dimension(0, 22)
        minimumSize = Dimension(0, 22)
    }

    private var beforeSelectedSource = ""
    private var beforeSelectedSourceIndex = 0

    var allowSourceSwitching = false

    init {
        layout = GridBagLayout()

        sourceSelectorLabel.font = sourceSelectorLabel.font.deriveFont(Font.BOLD, 12.5f)
        sourceSelectorLabel.horizontalAlignment = JLabel.LEFT
        headerPanel.add(sourceSelectorLabel, BorderLayout.WEST)

        val topContainer = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            add(headerPanel)
            add(Box.createVerticalStrut(4))
            add(filterField)
        }

        add(topContainer, GridBagConstraints().apply {
            gridx = 0
            gridy = 0
            weightx = 1.0
            fill = GridBagConstraints.HORIZONTAL
            insets = Insets(0, 0, 4, 0)
        })

        sourceSelector.selectionMode = ListSelectionModel.SINGLE_SELECTION

        sourceSelectorScroll.setViewportView(sourceSelector)
        sourceSelectorScroll.verticalScrollBarPolicy = JScrollPane.VERTICAL_SCROLLBAR_ALWAYS
        sourceSelectorScroll.horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED

        add(sourceSelectorScroll, GridBagConstraints().apply {
            gridx = 0
            gridy = 1

            weightx = 1.0
            weighty = 1.0
            fill = GridBagConstraints.BOTH

            ipadx = 120
            ipady = 20
        })

        //different icons
        sourceSelector.cellRenderer = SourcesListIconRenderer(inputSourceManager)

        sourceSelectorCreateBtt.addActionListener {
            dialogFactory.createSourceExDialog()
        }

        sourceSelectorButtonsContainer = JPanel(GridLayout(1, 2, 6, 0))

        sourceSelectorButtonsContainer.add(sourceSelectorCreateBtt)
        sourceSelectorButtonsContainer.add(sourceSelectorDeleteBtt)
        sourceSelectorDeleteBtt.isEnabled = false

        add(sourceSelectorButtonsContainer, GridBagConstraints().apply {
            gridx = 0
            gridy = 2
            weightx = 1.0
            fill = GridBagConstraints.HORIZONTAL
            insets = Insets(6, 0, 0, 0)
        })

        registerListeners()
    }

    private fun registerListeners() {
        filterField.document.addDocumentListener(object : javax.swing.event.DocumentListener {
            override fun insertUpdate(e: javax.swing.event.DocumentEvent?) = updateSourcesList()
            override fun removeUpdate(e: javax.swing.event.DocumentEvent?) = updateSourcesList()
            override fun changedUpdate(e: javax.swing.event.DocumentEvent?) = updateSourcesList()
        })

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

                                    } else {
                                        //check if the user requested the pause or if it was due to one shoot analysis when selecting images
                                        if (pipelineManager.pauseReason !== PipelineManager.PauseReason.IMAGE_ONE_ANALYSIS) {
                                            sourceSelector.setSelectedIndex(beforeSelectedSourceIndex)
                                        } else { //handling pausing
                                            pipelineManager.requestSetPaused(false)
                                            inputSourceManager.requestSetInputSource(source)
                                            beforeSelectedSource = source
                                            beforeSelectedSourceIndex = sourceSelector.selectedIndex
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
            val query = filterField.text.trim().lowercase()

            val prevSelected = sourceSelector.selectedValue

            inputSourceManager.sortedInputSources.forEach { source ->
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
        }
    }

    fun getIndexOf(name: String): Int {
        for (i in 0 until sourceSelector.model.size) {
            if (sourceSelector.model.getElementAt(i) == name)
                return i
        }

        return 0
    }

}
