/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui.component.visualizer

import com.github.serivesmejia.eocvsim.gui.DialogFactory
import com.github.serivesmejia.eocvsim.gui.EOCVSimIconLibrary
import com.github.serivesmejia.eocvsim.gui.Visualizer
import com.github.serivesmejia.eocvsim.gui.dialog.Output
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.pipeline.compiled.CompiledPipelineManager
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.workspace.WorkspaceManager
import com.github.serivesmejia.eocvsim.workspace.util.VSCodeLauncher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.deltacv.eocvsim.sandbox.nio.SandboxFileSystem
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.Font
import java.awt.Insets
import java.nio.file.Path
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JMenu
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import javax.swing.UIManager

class ProjectHeaderBar : JPanel(BorderLayout(6, 0)), KoinComponent {

    private val workspaceManager: WorkspaceManager by inject()
    private val pipelineManager: PipelineManager by inject()
    private val dialogFactory: DialogFactory by inject()
    private val visualizer: Visualizer by inject()
    private val onMainUpdate: EventHandler by inject(named("onMainLoop"))

    private val launchScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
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
        menu.add(JMenuItem("Close Project").apply {
            isEnabled = !workspaceManager.isDefaultWorkspace
            addActionListener {
                if (!workspaceManager.canCloseCurrentWorkspace()) return@addActionListener
                onMainUpdate.once {
                    workspaceManager.workspaceFile = CompiledPipelineManager.DEF_WORKSPACE_FOLDER
                }
            }
        })

        val pluginItems = buildGroupedPluginMenuItems(workspaceManager) { getOrCreateActionFs() }
        if (pluginItems.isNotEmpty()) {
            menu.addSeparator()
            pluginItems.forEach { menu.add(it) }
        }

        menu.show(projectSelectorButton, 0, projectSelectorButton.height + 2)
    }
}

internal fun buildGroupedPluginMenuItems(
    workspaceManager: WorkspaceManager,
    fsProvider: () -> SandboxFileSystem
): List<JMenuItem> {
    val enabledActions = workspaceManager.registeredActions.filter {
        runCatching { it.isEnabled() }.getOrDefault(false)
    }
    if (enabledActions.isEmpty()) return emptyList()

    val grouped = linkedMapOf<String, MutableList<org.deltacv.eocvsim.plugin.api.WorkspaceActionDescriptor>>()
    for (action in enabledActions) {
        val owner = workspaceManager.actionOwnerName(action.id)?.takeIf { it.isNotBlank() } ?: "Plugins"
        grouped.getOrPut(owner) { mutableListOf() }.add(action)
    }

    val items = mutableListOf<JMenuItem>()
    for ((owner, actions) in grouped) {
        if (actions.size == 1) {
            val action = actions[0]
            items.add(JMenuItem(action.title, action.icon).apply {
                addActionListener { action.onAction(fsProvider()) }
            })
        } else {
            val submenu = JMenu(owner)
            for (action in actions) {
                submenu.add(JMenuItem(action.title, action.icon).apply {
                    addActionListener { action.onAction(fsProvider()) }
                })
            }
            items.add(submenu)
        }
    }
    return items
}
