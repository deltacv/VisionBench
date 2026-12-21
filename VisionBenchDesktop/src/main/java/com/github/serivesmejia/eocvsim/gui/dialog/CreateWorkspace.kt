/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui.dialog

import com.github.serivesmejia.eocvsim.config.ConfigManager
import com.github.serivesmejia.eocvsim.gui.DialogFactory
import com.github.serivesmejia.eocvsim.gui.EOCVSimIconLibrary
import com.github.serivesmejia.eocvsim.gui.Visualizer
import com.github.serivesmejia.eocvsim.pipeline.compiled.CompiledPipelineManager
import com.github.serivesmejia.eocvsim.util.io.EOCVSimFolder
import com.github.serivesmejia.eocvsim.workspace.WorkspaceManager
import org.deltacv.eocvsim.plugin.api.WorkspaceTemplateDescriptor
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.io.File
import java.util.Locale
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.ButtonGroup
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JDialog
import javax.swing.JFileChooser
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextField
import javax.swing.JToggleButton
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

class CreateWorkspace : KoinComponent {

    companion object {
        private val INVALID_NAME_CHARS = setOf('<', '>', ':', '"', '|', '?', '*')
        private val RESERVED_WINDOWS_NAMES = setOf(
            "CON", "PRN", "AUX", "NUL",
            "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
            "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"
        )
    }

    val visualizer: Visualizer by inject()
    val workspaceManager: WorkspaceManager by inject()
    val configManager: ConfigManager by inject()
    val dialogFactory: DialogFactory by inject()

    val dialog = JDialog(visualizer.frame)

    private val defaultLocation = configManager.config.lastProjectParentPath
        ?.takeIf { it.isNotBlank() }
        ?: EOCVSimFolder.projectsFolder.absolutePath

    private val nameField = JTextField()
    private val locationField = JTextField(defaultLocation)
    private val previewLabel = JLabel()
    private val validationLabel = JLabel(" ")
    private val createButton = JButton("Create Project")

    private var selectedTemplate: WorkspaceTemplateDescriptor? = null

    init {
        dialog.isModal = true
        dialog.title = "New Project"
        dialog.layout = BorderLayout(0, 10)

        val rootPanel = JPanel(BorderLayout(12, 12)).apply {
            border = BorderFactory.createEmptyBorder(16, 18, 14, 18)
        }

        // Top header + IntelliJ-style Project Name / Location inputs
        val headerAndFormPanel = JPanel(GridBagLayout())

        val titleLabel = JLabel("<html><b>Create a VisionBench Project</b></html>").apply {
            font = font.deriveFont(16f)
        }
        val subtitleLabel = JLabel("Choose a project name, location, and starter template (Java, plugin, or hybrid).").apply {
            foreground = UIManager.getColor("Label.disabledForeground") ?: Color.GRAY
        }

        headerAndFormPanel.add(titleLabel, GridBagConstraints().apply {
            gridx = 0; gridy = 0; gridwidth = 3
            anchor = GridBagConstraints.WEST
            insets = Insets(0, 0, 2, 0)
        })
        headerAndFormPanel.add(subtitleLabel, GridBagConstraints().apply {
            gridx = 0; gridy = 1; gridwidth = 3
            anchor = GridBagConstraints.WEST
            insets = Insets(0, 0, 12, 0)
        })

        // Initial non-colliding project name
        nameField.text = suggestAvailableProjectName(File(defaultLocation))
        nameField.columns = 28

        headerAndFormPanel.add(JLabel("Name:"), GridBagConstraints().apply {
            gridx = 0; gridy = 2
            anchor = GridBagConstraints.WEST
            insets = Insets(0, 0, 6, 10)
        })
        headerAndFormPanel.add(nameField, GridBagConstraints().apply {
            gridx = 1; gridy = 2; gridwidth = 2
            weightx = 1.0
            fill = GridBagConstraints.HORIZONTAL
            insets = Insets(0, 0, 6, 0)
        })

        val browseBtn = JButton("Browse...")
        browseBtn.addActionListener {
            dialogFactory.createFileChooser(
                dialog,
                DialogFactory.FileChooser.Mode.DIRECTORY_SELECT,
                locationField.text.trim()
            ).addCloseListener { option, selectedFile, _ ->
                if (option == JFileChooser.APPROVE_OPTION && selectedFile != null) {
                    locationField.text = selectedFile.absolutePath
                }
            }
        }

        headerAndFormPanel.add(JLabel("Location:"), GridBagConstraints().apply {
            gridx = 0; gridy = 3
            anchor = GridBagConstraints.WEST
            insets = Insets(0, 0, 6, 10)
        })
        headerAndFormPanel.add(locationField, GridBagConstraints().apply {
            gridx = 1; gridy = 3
            weightx = 1.0
            fill = GridBagConstraints.HORIZONTAL
            insets = Insets(0, 0, 6, 6)
        })
        headerAndFormPanel.add(browseBtn, GridBagConstraints().apply {
            gridx = 2; gridy = 3
            insets = Insets(0, 0, 6, 0)
        })

        previewLabel.font = previewLabel.font.deriveFont(Font.PLAIN, 11.5f)
        previewLabel.foreground = UIManager.getColor("Label.disabledForeground") ?: Color.GRAY
        headerAndFormPanel.add(previewLabel, GridBagConstraints().apply {
            gridx = 1; gridy = 4; gridwidth = 2
            anchor = GridBagConstraints.WEST
            fill = GridBagConstraints.HORIZONTAL
            insets = Insets(0, 0, 2, 0)
        })

        validationLabel.font = validationLabel.font.deriveFont(Font.PLAIN, 11.5f)
        validationLabel.foreground = UIManager.getColor("Actions.Red") ?: Color(210, 75, 75)
        headerAndFormPanel.add(validationLabel, GridBagConstraints().apply {
            gridx = 1; gridy = 5; gridwidth = 2
            anchor = GridBagConstraints.WEST
            fill = GridBagConstraints.HORIZONTAL
        })

        rootPanel.add(headerAndFormPanel, BorderLayout.NORTH)

        // Center templates selector (scrollable list of selectable cards)
        val templates = workspaceManager.registeredTemplates
        val templatesContainer = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = BorderFactory.createEmptyBorder(4, 4, 4, 4)
        }

        val templateGroup = ButtonGroup()
        val preferredDefaultId = if (templates.any { it.id == "gradle" }) "gradle" else templates.firstOrNull()?.id

        for ((index, template) in templates.withIndex()) {
            val card = createTemplateCard(template, templateGroup)
            if (template.id == preferredDefaultId || (preferredDefaultId == null && index == 0)) {
                card.isSelected = true
                selectedTemplate = template
            }
            templatesContainer.add(card)
            templatesContainer.add(Box.createVerticalStrut(6))
        }

        val templatesScroll = JScrollPane(templatesContainer).apply {
            border = BorderFactory.createTitledBorder("Template")
            verticalScrollBarPolicy = JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED
            horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
            preferredSize = Dimension(540, 220)
        }
        rootPanel.add(templatesScroll, BorderLayout.CENTER)

        // Bottom actions bar
        val bottomPanel = JPanel(BorderLayout())
        val openExistingButton = JButton("Open Existing Project...").apply {
            addActionListener {
                dialog.dispose()
                visualizer.selectPipelinesWorkspace()
            }
        }
        val cancelButton = JButton("Cancel").apply {
            addActionListener { dialog.dispose() }
        }
        createButton.addActionListener {
            onCreateClicked()
        }

        val rightButtons = JPanel(FlowLayout(FlowLayout.RIGHT, 8, 0)).apply {
            add(cancelButton)
            add(createButton)
        }

        bottomPanel.add(openExistingButton, BorderLayout.WEST)
        bottomPanel.add(rightButtons, BorderLayout.EAST)
        rootPanel.add(bottomPanel, BorderLayout.SOUTH)

        val docListener = object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent?) = validateInputs()
            override fun removeUpdate(e: DocumentEvent?) = validateInputs()
            override fun changedUpdate(e: DocumentEvent?) = validateInputs()
        }
        nameField.document.addDocumentListener(docListener)
        locationField.document.addDocumentListener(docListener)

        dialog.contentPane.add(rootPanel, BorderLayout.CENTER)
        dialog.rootPane.defaultButton = createButton
        dialog.minimumSize = Dimension(560, 440)
        dialog.pack()
        dialog.setLocationRelativeTo(visualizer.frame)

        validateInputs()

        SwingUtilities.invokeLater {
            nameField.requestFocusInWindow()
            nameField.selectAll()
        }

        dialog.defaultCloseOperation = JDialog.DISPOSE_ON_CLOSE
        dialog.isVisible = true
    }

    private fun createTemplateCard(
        template: WorkspaceTemplateDescriptor,
        group: ButtonGroup
    ): JToggleButton {
        val icon: Icon = template.icon ?: when (template.id) {
            "gradle" -> EOCVSimIconLibrary.icoVsCode.scaleToFit(36, 36)
            "default" -> EOCVSimIconLibrary.icoGears.scaleToFit(36, 36)
            else -> EOCVSimIconLibrary.icoFolder.scaleToFit(36, 36)
        }

        val card = JToggleButton(
            "<html><b>${escapeHtml(template.name)}</b><br><span style='font-size: 10px;'>${escapeHtml(template.description)}</span></html>",
            icon
        ).apply {
            horizontalAlignment = SwingConstants.LEFT
            horizontalTextPosition = SwingConstants.RIGHT
            iconTextGap = 14
            alignmentX = Component.LEFT_ALIGNMENT
            maximumSize = Dimension(Int.MAX_VALUE, 68)
            preferredSize = Dimension(500, 64)
            margin = Insets(8, 12, 8, 12)
            addActionListener {
                selectedTemplate = template
                validateInputs()
            }
        }
        group.add(card)
        return card
    }

    private fun suggestAvailableProjectName(locationDir: File): String {
        var index = 1
        while (true) {
            val candidate = "VisionProject$index"
            if (!File(locationDir, candidate).exists()) {
                return candidate
            }
            index++
        }
    }

    private fun validateInputs() {
        val rawName = nameField.text
        val trimmedName = rawName.trim()
        val locationRaw = locationField.text.trim()

        val nameError = validateProjectName(rawName, trimmedName)
        val locationDir = if (locationRaw.isNotEmpty()) File(locationRaw) else null
        val targetDir = if (locationDir != null && trimmedName.isNotEmpty()) File(locationDir, trimmedName) else null

        previewLabel.text = if (targetDir != null) {
            "Project will be created in: ${targetDir.absolutePath}"
        } else {
            "Project will be created in: "
        }

        val errorMsg = nameError
            ?: validateLocation(locationDir)
            ?: validateTargetDir(targetDir)
            ?: if (selectedTemplate == null) "Select a project template" else null

        if (errorMsg != null) {
            validationLabel.text = errorMsg
            createButton.isEnabled = false
        } else {
            validationLabel.text = " "
            createButton.isEnabled = true
        }
    }

    private fun validateProjectName(rawName: String, trimmedName: String): String? {
        if (trimmedName.isEmpty()) return "Project name cannot be empty"
        if (rawName != trimmedName) return "Project name cannot start or end with spaces"
        if (trimmedName == "." || trimmedName == "..") return "Invalid project name"
        if (trimmedName.contains('/') || trimmedName.contains('\\')) {
            return "Project name cannot contain path separators"
        }
        if (trimmedName.endsWith(".")) return "Project name cannot end with a dot"
        if (trimmedName.any { it.code < 0x20 || it in INVALID_NAME_CHARS }) {
            return "Project name contains invalid characters"
        }
        val baseName = trimmedName.substringBefore('.').uppercase(Locale.ROOT)
        if (baseName in RESERVED_WINDOWS_NAMES) {
            return "'$baseName' is a reserved system name"
        }
        return null
    }

    private fun validateLocation(locationDir: File?): String? {
        if (locationDir == null) return "Location cannot be empty"
        if (locationDir.exists() && !locationDir.isDirectory) {
            return "Location must be a directory, not a file"
        }
        if (isInsideDefaultWorkspace(locationDir)) {
            return "Cannot create projects inside the internal default scratchpad"
        }

        var probe: File? = locationDir
        while (probe != null && !probe.exists()) {
            probe = probe.parentFile
        }
        if (probe == null || !probe.isDirectory || !probe.canWrite()) {
            return "Location is not writable"
        }
        return null
    }

    private fun validateTargetDir(targetDir: File?): String? {
        if (targetDir == null) return "Invalid project folder"
        if (isInsideDefaultWorkspace(targetDir)) {
            return "Cannot create projects inside the internal default scratchpad"
        }
        if (targetDir.exists()) {
            if (!targetDir.isDirectory) {
                return "Target path already exists as a file"
            }
            val children = targetDir.listFiles()
            if (children != null && children.isNotEmpty()) {
                return "Target folder already exists and is not empty"
            }
        }
        return null
    }

    private fun isInsideDefaultWorkspace(file: File): Boolean {
        val candidatePath = runCatching { file.toPath().toAbsolutePath().normalize() }.getOrNull() ?: return false
        val defPath = runCatching {
            CompiledPipelineManager.DEF_WORKSPACE_FOLDER.toPath().toAbsolutePath().normalize()
        }.getOrNull() ?: return false
        return candidatePath.startsWith(defPath)
    }

    private fun onCreateClicked() {
        validateInputs()
        if (!createButton.isEnabled) return

        val template = selectedTemplate ?: return
        val locationDir = File(locationField.text.trim())
        val targetDir = File(locationDir, nameField.text.trim())

        if (!workspaceManager.canCloseCurrentWorkspace()) return

        if (!locationDir.exists()) {
            locationDir.mkdirs()
        }

        configManager.config.lastProjectParentPath = locationDir.absolutePath
        configManager.saveToFile()

        dialog.dispose()
        visualizer.createProjectFromTemplate(targetDir, template)
    }

    private fun escapeHtml(input: String): String =
        input.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")

}
