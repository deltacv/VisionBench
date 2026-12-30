/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui.dialog

import com.github.serivesmejia.eocvsim.gui.util.icon.SwingApiIcons
import com.github.serivesmejia.eocvsim.workspace.WorkspaceManager
import org.deltacv.eocvsim.plugin.api.ApiIcon
import org.deltacv.eocvsim.plugin.api.ConfigFieldSchema
import org.deltacv.eocvsim.plugin.api.ConfigFieldType
import org.deltacv.eocvsim.plugin.api.ConfigPathPickerMode
import org.deltacv.eocvsim.plugin.api.PluginWorkspaceConfig
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Frame
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.io.File
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JDialog
import javax.swing.JFileChooser
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JSpinner
import javax.swing.JTextField
import javax.swing.SpinnerNumberModel
import javax.swing.UIManager

/**
 * Interactive Swing settings dialog for `eocvsim_workspace.json`,
 * rendering core workspace fields plus all registered plugin [org.deltacv.eocvsim.plugin.api.ConfigSectionSchema]s.
 */
class WorkspaceConfigDialog(
    owner: Frame?,
    private val workspaceManager: WorkspaceManager
) : JDialog(owner, "Workspace Settings", true) {

    private val cfg = workspaceManager.workspaceConfig

    private val javaEnabledCheck = JCheckBox("Enable Java Pipeline Compilation", cfg.javaCompilationEnabled)
    private val sourcesPathField = JTextField(cfg.sourcesPath ?: ".", 24)
    private val resourcesPathField = JTextField(cfg.resourcesPath ?: ".", 24)

    private val pluginApplyCallbacks = mutableListOf<() -> Unit>()

    init {
        layout = BorderLayout(0, 8)
        preferredSize = Dimension(540, 480)

        val content = JPanel(GridBagLayout()).apply {
            border = BorderFactory.createEmptyBorder(12, 16, 12, 16)
        }

        var row = 0
        row = addSectionHeader(content, row, "Core Workspace", "Configure Java sources and resources for this project.")
        row = addFullRow(content, row, javaEnabledCheck)
        row = addPathRow(content, row, "Sources Path", sourcesPathField, ConfigPathPickerMode.DIR)
        row = addPathRow(content, row, "Resources Path", resourcesPathField, ConfigPathPickerMode.DIR)

        val schemas = workspaceManager.registeredPluginConfigSchemas
        for ((pluginId, schema) in schemas) {
            row = addSectionHeader(content, row, schema.title ?: pluginId, schema.description ?: "")
            val pluginCfg = cfg.plugins.getOrPut(pluginId) { PluginWorkspaceConfig() }

            for (field in schema.pathFields) {
                val initial = pluginCfg.paths[field.key] ?: (field.defaultValue as? String ?: "")
                val tf = JTextField(initial, 24).apply {
                    toolTipText = field.description.ifBlank { null }
                }
                row = addPathRow(content, row, field.label, tf, field.pathPicker)
                pluginApplyCallbacks += {
                    pluginCfg.paths[field.key] = tf.text.trim()
                }
            }

            for (field in (schema.settingFields + schema.fields)) {
                val rawVal = pluginCfg.settings[field.key] ?: field.defaultValue
                val (comp, reader) = createFieldEditor(field, rawVal)
                row = addLabeledRow(content, row, field.label, field.description, comp)
                pluginApplyCallbacks += {
                    pluginCfg.settings[field.key] = reader()
                }
            }
        }

        // Bottom spacer
        content.add(JPanel(), GridBagConstraints().apply {
            gridx = 0
            gridy = row
            weighty = 1.0
            fill = GridBagConstraints.VERTICAL
        })

        val scroll = JScrollPane(content).apply {
            border = BorderFactory.createEmptyBorder()
            verticalScrollBar.unitIncrement = 16
        }
        add(scroll, BorderLayout.CENTER)

        val footer = JPanel(FlowLayout(FlowLayout.RIGHT, 8, 8)).apply {
            border = BorderFactory.createMatteBorder(1, 0, 0, 0, UIManager.getColor("Separator.foreground"))
            add(JButton("Cancel").apply {
                addActionListener { dispose() }
            })
            add(JButton("Save").apply {
                putClientProperty("JButton.buttonType", "roundRect")
                addActionListener {
                    applyAndSave()
                    dispose()
                }
            })
        }
        add(footer, BorderLayout.SOUTH)

        pack()
        setLocationRelativeTo(owner)
    }

    private fun createFieldEditor(
        field: ConfigFieldSchema,
        rawVal: Any?
    ): Pair<java.awt.Component, () -> Any?> = when (field.type) {
        ConfigFieldType.BOOLEAN -> {
            val cb = JCheckBox("", (rawVal as? Boolean) ?: false)
            cb to { cb.isSelected }
        }
        ConfigFieldType.NUMBER -> {
            val v = (rawVal as? Number)?.toDouble() ?: 0.0
            val spinner = JSpinner(SpinnerNumberModel(v, -1e9, 1e9, 1.0))
            spinner to { (spinner.value as Number).toDouble() }
        }
        ConfigFieldType.STRING_LIST -> {
            val listText = (rawVal as? Iterable<*>)?.joinToString(", ") { it?.toString() ?: "" } ?: (rawVal?.toString() ?: "")
            val tf = JTextField(listText, 24)
            tf to { tf.text.split(',').map { it.trim() }.filter { it.isNotEmpty() } }
        }
        ConfigFieldType.STRING -> {
            val tf = JTextField(rawVal?.toString() ?: "", 24)
            tf to { tf.text }
        }
    }

    private fun addSectionHeader(panel: JPanel, startRow: Int, title: String, desc: String): Int {
        var r = startRow
        val titleLbl = JLabel(title).apply {
            font = font.deriveFont(Font.BOLD, 13f)
        }
        panel.add(titleLbl, GridBagConstraints().apply {
            gridx = 0
            gridy = r++
            gridwidth = 2
            weightx = 1.0
            fill = GridBagConstraints.HORIZONTAL
            insets = Insets(if (startRow == 0) 0 else 12, 0, 2, 0)
        })
        if (desc.isNotBlank()) {
            val descLbl = JLabel(desc).apply {
                foreground = UIManager.getColor("Label.disabledForeground")
                font = font.deriveFont(11.5f)
            }
            panel.add(descLbl, GridBagConstraints().apply {
                gridx = 0
                gridy = r++
                gridwidth = 2
                weightx = 1.0
                fill = GridBagConstraints.HORIZONTAL
                insets = Insets(0, 0, 6, 0)
            })
        }
        return r
    }

    private fun addFullRow(panel: JPanel, row: Int, comp: java.awt.Component): Int {
        panel.add(comp, GridBagConstraints().apply {
            gridx = 0
            gridy = row
            gridwidth = 2
            weightx = 1.0
            fill = GridBagConstraints.HORIZONTAL
            insets = Insets(3, 0, 3, 0)
        })
        return row + 1
    }

    private fun addLabeledRow(
        panel: JPanel,
        row: Int,
        label: String,
        desc: String,
        comp: java.awt.Component
    ): Int {
        val lbl = JLabel(label).apply {
            toolTipText = desc.ifBlank { null }
        }
        panel.add(lbl, GridBagConstraints().apply {
            gridx = 0
            gridy = row
            anchor = GridBagConstraints.WEST
            insets = Insets(4, 0, 4, 12)
        })
        panel.add(comp, GridBagConstraints().apply {
            gridx = 1
            gridy = row
            weightx = 1.0
            fill = GridBagConstraints.HORIZONTAL
            insets = Insets(4, 0, 4, 0)
        })
        return row + 1
    }

    private fun addPathRow(
        panel: JPanel,
        row: Int,
        label: String,
        field: JTextField,
        pickerMode: ConfigPathPickerMode?
    ): Int {
        val rowPanel = JPanel(BorderLayout(6, 0)).apply {
            add(field, BorderLayout.CENTER)
            if (pickerMode != null) {
                val browse = JButton(SwingApiIcons.resolve(ApiIcon.FOLDER, 14)).apply {
                    toolTipText = "Browse..."
                    margin = Insets(2, 6, 2, 6)
                    addActionListener {
                        val wsRoot = workspaceManager.workspaceFile
                        val chooser = JFileChooser(wsRoot).apply {
                            fileSelectionMode = if (pickerMode == ConfigPathPickerMode.DIR) {
                                JFileChooser.DIRECTORIES_ONLY
                            } else {
                                JFileChooser.FILES_AND_DIRECTORIES
                            }
                        }
                        if (chooser.showOpenDialog(this@WorkspaceConfigDialog) == JFileChooser.APPROVE_OPTION) {
                            val selected: File = chooser.selectedFile ?: return@addActionListener
                            val rel = runCatching {
                                wsRoot.toPath().toAbsolutePath().normalize()
                                    .relativize(selected.toPath().toAbsolutePath().normalize())
                                    .toString()
                                    .replace('\\', '/')
                                    .ifBlank { "." }
                            }.getOrElse { selected.absolutePath }
                            field.text = rel
                        }
                    }
                }
                add(browse, BorderLayout.EAST)
            }
        }
        return addLabeledRow(panel, row, label, "", rowPanel)
    }

    private fun applyAndSave() {
        cfg.javaCompilationEnabled = javaEnabledCheck.isSelected
        cfg.sourcesPath = sourcesPathField.text.trim().ifBlank { "." }
        cfg.resourcesPath = resourcesPathField.text.trim().ifBlank { "." }
        pluginApplyCallbacks.forEach { it() }
        workspaceManager.workspaceConfig = cfg
    }
}
