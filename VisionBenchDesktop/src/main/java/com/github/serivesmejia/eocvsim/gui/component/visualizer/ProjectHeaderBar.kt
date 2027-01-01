/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui.component.visualizer

import com.github.serivesmejia.eocvsim.gui.DialogFactory
import com.github.serivesmejia.eocvsim.gui.EOCVSimIconLibrary
import com.github.serivesmejia.eocvsim.gui.Visualizer
import com.github.serivesmejia.eocvsim.gui.dialog.Output
import com.github.serivesmejia.eocvsim.gui.dialog.WorkspaceConfigDialog
import com.github.serivesmejia.eocvsim.gui.util.icon.SwingApiIcons
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.pipeline.compiled.CompiledPipelineManager
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.workspace.WorkspaceManager
import com.github.serivesmejia.eocvsim.workspace.util.VSCodeLauncher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.deltacv.eocvsim.plugin.api.PipelineManagerApi
import org.deltacv.eocvsim.plugin.api.WorkspaceActionDescriptor
import org.deltacv.eocvsim.plugin.api.WorkspaceActionField
import org.deltacv.eocvsim.plugin.api.WorkspaceActionInputs
import org.deltacv.eocvsim.plugin.api.WorkspaceActionOption
import org.deltacv.eocvsim.plugin.api.WorkspaceActionResult
import org.deltacv.eocvsim.plugin.api.WorkspaceActionUploadedFile
import org.deltacv.eocvsim.sandbox.nio.SandboxFileSystem
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.io.File
import java.nio.file.Path
import javax.swing.BorderFactory
import javax.swing.DefaultListCellRenderer
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JFileChooser
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JMenu
import javax.swing.JMenuItem
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JScrollPane
import javax.swing.JSpinner
import javax.swing.JTextArea
import javax.swing.JTextField
import javax.swing.SpinnerNumberModel
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.filechooser.FileNameExtensionFilter

class ProjectHeaderBar : JPanel(BorderLayout(6, 0)), KoinComponent {

    private val workspaceManager: WorkspaceManager by inject()
    private val pipelineManager: PipelineManager by inject()
    private val dialogFactory: DialogFactory by inject()
    private val visualizer: Visualizer by inject()
    private val onMainUpdate: EventHandler by inject(named("onMainLoop"))

    private var cachedActionFs: SandboxFileSystem? = null
    private var cachedActionFsRoot: Path? = null

    private val folderIcon by EOCVSimIconLibrary.icoFolder.lazyResized(15, 15)
    private val hammerIcon by EOCVSimIconLibrary.icoHammer.lazyResized(15, 15)

    val projectSelectorButton = JButton().apply {
        horizontalAlignment = SwingConstants.LEFT
        iconTextGap = 8
        margin = Insets(5, 8, 5, 8)
        isFocusPainted = false
        font = font.deriveFont(Font.BOLD, 12.5f)
        putClientProperty("JButton.buttonType", "toolBarButton")
        toolTipText = "Switch or manage VisionBench project"
    }

    val buildJavaButton = JButton(hammerIcon).apply {
        margin = Insets(5, 7, 5, 7)
        isFocusPainted = false
        putClientProperty("JButton.buttonType", "toolBarButton")
        toolTipText = "Build Java Files"
        preferredSize = Dimension(30, 28)
    }

    init {
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 1, 0, UIManager.getColor("Separator.foreground")),
            BorderFactory.createEmptyBorder(5, 10, 5, 10)
        )

        projectSelectorButton.icon = folderIcon
        projectSelectorButton.addActionListener { showProjectMenu() }

        buildJavaButton.addActionListener {
            if (workspaceManager.workspaceConfig.javaCompilationEnabled) {
                pipelineManager.compiledPipelineManager.asyncBuild()
            }
        }

        add(projectSelectorButton, BorderLayout.CENTER)
        add(buildJavaButton, BorderLayout.EAST)

        refresh()
    }

    private fun getOrCreateActionFs(): SandboxFileSystem {
        val currentRoot = workspaceManager.workspaceFile.toPath().toAbsolutePath().normalize()
        val existing = cachedActionFs
        if (existing != null && existing.isOpen && cachedActionFsRoot == currentRoot) {
            return existing
        }
        existing?.close()
        val created = SandboxFileSystem.fromDirectory(
            rootDirectory = currentRoot,
            scopeId = "sidebar-project-actions",
            readOnlyPaths = setOf("eocvsim_workspace.json")
        )
        cachedActionFs = created
        cachedActionFsRoot = currentRoot
        return created
    }

    fun refresh() {
        SwingUtilities.invokeLater {
            val isScratchpad = workspaceManager.isDefaultWorkspace
            val displayName = if (isScratchpad) {
                "Scratchpad (No Project)"
            } else {
                workspaceManager.workspaceFile.name
            }

            projectSelectorButton.text = "$displayName  \u25BE"
            projectSelectorButton.foreground = if (isScratchpad) {
                UIManager.getColor("Label.disabledForeground")
            } else {
                UIManager.getColor("Label.foreground")
            }

            syncBuildState()
        }
    }

    fun syncBuildState() {
        SwingUtilities.invokeLater {
            val javaEnabled = workspaceManager.workspaceConfig.javaCompilationEnabled
            val buildRunning = pipelineManager.compiledPipelineManager.isBuildRunning
            buildJavaButton.isVisible = javaEnabled
            buildJavaButton.isEnabled = javaEnabled && !buildRunning
            buildJavaButton.toolTipText = if (buildRunning) "Building Java Files..." else "Build Java Files"
            revalidate()
            repaint()
        }
    }

    private fun showProjectMenu() {
        val menu = JPopupMenu()

        menu.add(JMenuItem("New Project...").apply {
            addActionListener { dialogFactory.createWorkspace() }
        })
        menu.add(JMenuItem("Open Project...").apply {
            addActionListener { visualizer.selectPipelinesWorkspace() }
        })
        menu.add(JMenuItem("Workspace Settings...", SwingApiIcons.resolve(org.deltacv.eocvsim.plugin.api.ApiIcon.SETTINGS)).apply {
            isEnabled = !workspaceManager.isDefaultWorkspace
            addActionListener {
                WorkspaceConfigDialog(visualizer.frame, workspaceManager).isVisible = true
                refresh()
            }
        })
        menu.add(JMenuItem("Close Project").apply {
            isEnabled = !workspaceManager.isDefaultWorkspace
            addActionListener {
                if (!workspaceManager.canCloseCurrentWorkspace()) return@addActionListener
                onMainUpdate.once {
                    workspaceManager.workspaceFile = CompiledPipelineManager.DEF_WORKSPACE_FOLDER
                }
            }
        })

        val pluginItems = buildGroupedPluginMenuItems(workspaceManager, visualizer.frame) { getOrCreateActionFs() }
        if (pluginItems.isNotEmpty()) {
            menu.addSeparator()
            pluginItems.forEach { menu.add(it) }
        }

        menu.show(projectSelectorButton, 0, projectSelectorButton.height + 2)
    }
}

internal fun buildGroupedPluginMenuItems(
    workspaceManager: WorkspaceManager,
    parentComponent: Component? = null,
    fsProvider: () -> SandboxFileSystem
): List<JMenuItem> {
    val enabledActions = workspaceManager.registeredActions.filter {
        runCatching { it.isEnabled() }.getOrDefault(false)
    }
    if (enabledActions.isEmpty()) return emptyList()

    val grouped = linkedMapOf<String, MutableList<WorkspaceActionDescriptor>>()
    for (action in enabledActions) {
        val owner = workspaceManager.actionOwnerName(action.id)?.takeIf { it.isNotBlank() } ?: "Plugins"
        grouped.getOrPut(owner) { mutableListOf() }.add(action)
    }

    val items = mutableListOf<JMenuItem>()
    for ((owner, actions) in grouped) {
        if (actions.size == 1) {
            val action = actions[0]
            items.add(JMenuItem(action.title, SwingApiIcons.resolve(action.apiIcon) ?: action.icon).apply {
                addActionListener { executeWorkspaceActionWithSwingUi(parentComponent, action, fsProvider()) }
            })
        } else {
            val submenu = JMenu(owner)
            for (action in actions) {
                submenu.add(JMenuItem(action.title, SwingApiIcons.resolve(action.apiIcon) ?: action.icon).apply {
                    addActionListener { executeWorkspaceActionWithSwingUi(parentComponent, action, fsProvider()) }
                })
            }
            items.add(submenu)
        }
    }
    return items
}

private val swingActionScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

internal fun executeWorkspaceActionWithSwingUi(
    parent: Component?,
    action: WorkspaceActionDescriptor,
    fs: SandboxFileSystem
) {
    executeDeclarativeActionWithSwingUi(
        parent = parent,
        title = action.title,
        description = action.description,
        icon = SwingApiIcons.resolve(action.apiIcon) ?: action.icon,
        submitLabel = action.submitLabel,
        confirmMessage = action.confirmMessage,
        destructive = action.destructive,
        fields = action.fields,
        executor = { inputs ->
            if (action.onSubmit != null) {
                action.onSubmit!!.invoke(fs, inputs)
            } else {
                action.onAction(fs)
                WorkspaceActionResult(true)
            }
        }
    )
}

internal fun executePipelineActionWithSwingUi(
    parent: Component?,
    action: PipelineManagerApi.PipelineActionDescriptor
) {
    executeDeclarativeActionWithSwingUi(
        parent = parent,
        title = action.label,
        description = action.tooltip ?: "",
        icon = SwingApiIcons.resolve(action.apiIcon) ?: action.icon,
        submitLabel = action.submitLabel,
        confirmMessage = action.confirmMessage,
        destructive = action.destructive,
        fields = action.fields,
        executor = { inputs ->
            if (action.onSubmit != null) {
                action.onSubmit!!.invoke(inputs)
            } else {
                action.onAction()
                WorkspaceActionResult(true)
            }
        }
    )
}

private fun executeDeclarativeActionWithSwingUi(
    parent: Component?,
    title: String,
    description: String,
    icon: Icon?,
    submitLabel: String,
    confirmMessage: String?,
    destructive: Boolean,
    fields: List<WorkspaceActionField>,
    executor: (WorkspaceActionInputs) -> WorkspaceActionResult
) {
    if (fields.isEmpty() && confirmMessage != null) {
        val confirm = JOptionPane.showConfirmDialog(
            parent,
            confirmMessage,
            title,
            JOptionPane.YES_NO_OPTION,
            if (destructive) JOptionPane.WARNING_MESSAGE else JOptionPane.QUESTION_MESSAGE
        )
        if (confirm != JOptionPane.YES_OPTION) return
    }

    val typedInputs: WorkspaceActionInputs = if (fields.isEmpty()) {
        WorkspaceActionInputs(emptyMap())
    } else {
        val panel = JPanel(GridBagLayout())
        var row = 0
        if (description.isNotBlank()) {
            panel.add(JLabel(description), GridBagConstraints().apply {
                gridx = 0
                gridy = row++
                gridwidth = 2
                anchor = GridBagConstraints.WEST
                insets = Insets(0, 0, 10, 0)
            })
        }
        if (confirmMessage != null) {
            panel.add(JLabel(confirmMessage), GridBagConstraints().apply {
                gridx = 0
                gridy = row++
                gridwidth = 2
                anchor = GridBagConstraints.WEST
                insets = Insets(0, 0, 8, 0)
            })
        }

        val extractors = mutableListOf<Pair<WorkspaceActionField, () -> Any?>>()
        for (field in fields) {
            panel.add(JLabel(field.label), GridBagConstraints().apply {
                gridx = 0
                gridy = row
                anchor = GridBagConstraints.NORTHWEST
                insets = Insets(6, 0, 4, 10)
            })

            val comp: Component = when (field) {
                is WorkspaceActionField.Text -> {
                    val tf = JTextField(field.defaultValue, 22)
                    extractors.add(field to { tf.text.trim() })
                    tf
                }
                is WorkspaceActionField.TextArea -> {
                    val ta = JTextArea(field.defaultValue, field.rows.coerceIn(2, 12), 26).apply {
                        lineWrap = true
                        wrapStyleWord = true
                        if (field.monospace) {
                            font = Font(Font.MONOSPACED, Font.PLAIN, font.size)
                        }
                    }
                    extractors.add(field to { ta.text })
                    JScrollPane(ta)
                }
                is WorkspaceActionField.Number -> {
                    val minVal = if (field.min.isFinite()) field.min else -1_000_000_000.0
                    val maxVal = if (field.max.isFinite()) field.max else 1_000_000_000.0
                    val initVal = field.defaultValue.coerceIn(minVal, maxVal)
                    val model = if (field.integerOnly) {
                        SpinnerNumberModel(
                            initVal.toInt(),
                            minVal.toInt(),
                            maxVal.toInt(),
                            field.step.toInt().coerceAtLeast(1)
                        )
                    } else {
                        SpinnerNumberModel(initVal, minVal, maxVal, field.step)
                    }
                    val spinner = JSpinner(model)
                    extractors.add(field to {
                        val n = spinner.value as Number
                        if (field.integerOnly) n.toInt() else n.toDouble()
                    })
                    spinner
                }
                is WorkspaceActionField.Select -> {
                    val opts = field.resolvedOptions()
                    val cb = JComboBox(opts.toTypedArray()).apply {
                        renderer = object : DefaultListCellRenderer() {
                            override fun getListCellRendererComponent(
                                list: JList<*>?,
                                value: Any?,
                                index: Int,
                                isSelected: Boolean,
                                cellHasFocus: Boolean
                            ): Component {
                                val c = super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus)
                                if (value is WorkspaceActionOption) {
                                    text = value.label
                                }
                                return c
                            }
                        }
                        val match = opts.firstOrNull { it.value == field.defaultValue }
                        if (match != null) selectedItem = match
                    }
                    extractors.add(field to { (cb.selectedItem as? WorkspaceActionOption)?.value ?: "" })
                    cb
                }
                is WorkspaceActionField.Checkbox -> {
                    val chk = JCheckBox("", field.defaultValue)
                    extractors.add(field to { chk.isSelected })
                    chk
                }
                is WorkspaceActionField.FileUpload -> {
                    var chosenFile: File? = null
                    val pathField = JTextField(16).apply { isEditable = false }
                    val browseBtn = JButton("Browse...").apply {
                        addActionListener {
                            val chooser = JFileChooser().apply {
                                if (field.acceptExtensions.isNotEmpty()) {
                                    val exts = field.acceptExtensions.map { it.trimStart('.') }.toTypedArray()
                                    fileFilter = FileNameExtensionFilter(exts.joinToString(", "), *exts)
                                }
                            }
                            if (chooser.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) {
                                chosenFile = chooser.selectedFile
                                pathField.text = chosenFile?.name ?: ""
                            }
                        }
                    }
                    val fileRow = JPanel(BorderLayout(6, 0)).apply {
                        add(pathField, BorderLayout.CENTER)
                        add(browseBtn, BorderLayout.EAST)
                    }
                    extractors.add(field to {
                        chosenFile?.let { WorkspaceActionUploadedFile(it.name, it.readBytes()) }
                    })
                    fileRow
                }
            }

            panel.add(comp, GridBagConstraints().apply {
                gridx = 1
                gridy = row++
                weightx = 1.0
                fill = GridBagConstraints.HORIZONTAL
                insets = Insets(4, 0, 4, 0)
            })
        }

        val options = arrayOf(submitLabel, "Cancel")
        val choice = JOptionPane.showOptionDialog(
            parent,
            panel,
            title,
            JOptionPane.OK_CANCEL_OPTION,
            if (destructive) JOptionPane.WARNING_MESSAGE else JOptionPane.PLAIN_MESSAGE,
            icon,
            options,
            options[0]
        )
        if (choice != 0) return

        val inputs = linkedMapOf<String, Any?>()
        for ((field, getter) in extractors) {
            val value = getter()
            val validationError = field.validateValue(value)
            if (validationError != null) {
                JOptionPane.showMessageDialog(
                    parent,
                    validationError,
                    title,
                    JOptionPane.WARNING_MESSAGE
                )
                return
            }
            inputs[field.id] = value
        }
        WorkspaceActionInputs(inputs)
    }

    val ownerWindow = parent?.let { SwingUtilities.getWindowAncestor(it) }
    ownerWindow?.cursor = Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR)

    swingActionScope.launch {
        val result = runCatching {
            executor(typedInputs)
        }.getOrElse { ex ->
            WorkspaceActionResult(false, ex.message ?: "Action failed")
        }

        SwingUtilities.invokeLater {
            ownerWindow?.cursor = Cursor.getDefaultCursor()
            if (!result.message.isNullOrBlank()) {
                JOptionPane.showMessageDialog(
                    parent,
                    result.message,
                    title,
                    if (result.success) JOptionPane.INFORMATION_MESSAGE else JOptionPane.ERROR_MESSAGE
                )
            }
            val openUrl = result.openUrl
            if (result.success && openUrl != null && openUrl.startsWith("#code:")) {
                val relPath = openUrl.removePrefix("#code:")
                runCatching {
                    org.koin.core.context.GlobalContext.get().get<Visualizer>().openWorkspaceFileEditor(relPath)
                }
            }
        }
    }
}
