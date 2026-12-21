/*
 * Copyright (c) 2021 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui.component.visualizer

import com.github.serivesmejia.eocvsim.LifecycleSignal
import com.github.serivesmejia.eocvsim.config.ConfigManager
import com.github.serivesmejia.eocvsim.gui.DialogFactory
import com.github.serivesmejia.eocvsim.gui.Visualizer
import com.github.serivesmejia.eocvsim.gui.dialog.Output
import com.github.serivesmejia.eocvsim.gui.util.GuiUtil
import com.github.serivesmejia.eocvsim.input.SourceType
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.pipeline.compiled.CompiledPipelineManager
import com.github.serivesmejia.eocvsim.plugin.output.PluginDialogSignal
import com.github.serivesmejia.eocvsim.plugin.output.PluginOutputHandler
import com.github.serivesmejia.eocvsim.util.FileFilters
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.util.exception.handling.CrashReport
import com.github.serivesmejia.eocvsim.workspace.WorkspaceManager
import com.github.serivesmejia.eocvsim.workspace.util.VSCodeLauncher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import org.deltacv.eocvsim.plugin.loader.PluginManager
import org.deltacv.eocvsim.sandbox.nio.SandboxFileSystem
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import java.awt.Component
import java.awt.Desktop
import java.io.File
import java.net.URI
import java.nio.file.Path
import javax.swing.JCheckBoxMenuItem
import javax.swing.JFileChooser
import javax.swing.JMenu
import javax.swing.JMenuBar
import javax.swing.JMenuItem
import javax.swing.JPopupMenu
import javax.swing.event.MenuEvent
import javax.swing.event.MenuListener

class TopMenuBar : JMenuBar(), KoinComponent {

    val visualizer: Visualizer by inject()
    val dialogFactory: DialogFactory by inject()
    val pluginManager: PluginManager by inject()
    val outputHandler: PluginOutputHandler by inject()
    val workspaceManager: WorkspaceManager by inject()
    val pipelineManager: PipelineManager by inject()
    val configManager: ConfigManager by inject()
    val onMainUpdate: EventHandler by inject(named("onMainLoop"))
    val lifecycleChannel: Channel<LifecycleSignal> by inject(named("lifecycle"))
    val scope: CoroutineScope by inject()

    companion object {
        val docsUrl = URI("https://docs.deltacv.org/eocv-sim/")
    }

    @JvmField val mFileMenu   = JMenu("File")
    @JvmField val mWorkspMenu = JMenu("Project")
    @JvmField val mHelpMenu   = JMenu("Help")

    @JvmField val workspCompile = JMenuItem("Build Java Files")
    @JvmField val workspJavaCompileToggle = JCheckBoxMenuItem("Enable Java Compilation")

    private val workspClose = JMenuItem("Close Project")
    private val openRecentMenu = JMenu("Open Recent")

    private val dynamicActionComponents = mutableListOf<Component>()

    private var cachedActionFs: SandboxFileSystem? = null
    private var cachedActionFsRoot: Path? = null

    init {
        val desktop = Desktop.getDesktop()
        // FILE
        val fileNew = JMenu("New")
        mFileMenu.add(fileNew)

        val fileNewInputSourceSubmenu = JMenu("Input Source")
        fileNew.add(fileNewInputSourceSubmenu)

        for (type in SourceType.values()) {
            if (type == SourceType.UNKNOWN) continue

            val fileNewInputSourceItem = JMenuItem(type.coolName)

            fileNewInputSourceItem.addActionListener {
                dialogFactory.createSourceDialog(type)
            }

            fileNewInputSourceSubmenu.add(fileNewInputSourceItem)
        }

        val fileSaveMat = JMenuItem("Screenshot Pipeline")

        fileSaveMat.addActionListener {
            val mat = Mat()
            visualizer.viewport.pollLastFrame(mat)
            Imgproc.cvtColor(mat, mat, Imgproc.COLOR_RGB2BGR)

            GuiUtil.saveMatFileChooser(
                visualizer.frame,
                mat,
                dialogFactory
            )

            mat.release()
        }
        mFileMenu.add(fileSaveMat)

        mFileMenu.addSeparator()

        if (desktop.isSupported(Desktop.Action.APP_PREFERENCES)) {
            desktop.setPreferencesHandler { dialogFactory.createConfigDialog() }
        } else {
            val editSettings = JMenuItem("Settings")
            editSettings.addActionListener { dialogFactory.createConfigDialog() }
            mFileMenu.add(editSettings)
        }

        val filePlugins = JMenuItem("Manage Plugins")
        filePlugins.addActionListener {
            outputHandler.sendDialogSignal(PluginDialogSignal.ShowPlugins)
        }

        mFileMenu.add(filePlugins)

        mFileMenu.addSeparator()

        val fileRestart = JMenuItem("Restart")

        fileRestart.addActionListener { onMainUpdate.once { lifecycleChannel.trySend(LifecycleSignal.Restart) } }

        mFileMenu.add(fileRestart)

        add(mFileMenu)

        // PROJECT (formerly Workspace)
        val projectNew = JMenuItem("New Project...")
        projectNew.addActionListener { dialogFactory.createWorkspace() }
        mWorkspMenu.add(projectNew)

        val projectOpen = JMenuItem("Open Project...")
        projectOpen.addActionListener { visualizer.selectPipelinesWorkspace() }
        mWorkspMenu.add(projectOpen)

        mWorkspMenu.add(openRecentMenu)

        workspClose.addActionListener {
            if (!workspaceManager.canCloseCurrentWorkspace()) return@addActionListener
            onMainUpdate.once {
                workspaceManager.workspaceFile = CompiledPipelineManager.DEF_WORKSPACE_FOLDER
            }
        }
        mWorkspMenu.add(workspClose)

        mWorkspMenu.addSeparator()

        workspCompile.addActionListener {
            if (workspaceManager.workspaceConfig.javaCompilationEnabled) {
                pipelineManager.compiledPipelineManager.asyncBuild()
            }
        }
        mWorkspMenu.add(workspCompile)

        workspJavaCompileToggle.addActionListener {
            val enabled = workspJavaCompileToggle.isSelected
            onMainUpdate.once {
                workspaceManager.setJavaCompilationEnabled(enabled)
                visualizer.syncJavaCompileButtonsEnabled()
            }
        }
        mWorkspMenu.add(workspJavaCompileToggle)

        val workspBuildOutput = JMenuItem("Output")
        workspBuildOutput.addActionListener {
            if (!Output.isAlreadyOpened)
                dialogFactory.createOutput(true)
        }
        mWorkspMenu.add(workspBuildOutput)

        val workspVSCodeOpen = JMenuItem("Open in VS Code")
        workspVSCodeOpen.addActionListener {
            VSCodeLauncher.asyncLaunch(workspaceManager.workspaceFile, scope)
        }
        mWorkspMenu.add(workspVSCodeOpen)

        mWorkspMenu.addMenuListener(object : MenuListener {
            override fun menuSelected(e: MenuEvent?) {
                refreshProjectMenu()
            }

            override fun menuDeselected(e: MenuEvent?) {}
            override fun menuCanceled(e: MenuEvent?) {}
        })

        workspaceManager.onWorkspaceChange.attach {
            closeCachedActionFs()
        }

        add(mWorkspMenu)

        // HELP
        val helpUsage = JMenuItem("Documentation")
        helpUsage.addActionListener {
            desktop.browse(docsUrl)
        }

        helpUsage.isEnabled = Desktop.isDesktopSupported()
        mHelpMenu.add(helpUsage)

        mHelpMenu.addSeparator()

        val helpExportLogs = JMenuItem("Export logs")
        helpExportLogs.addActionListener {
            var crashReport: CrashReport

            try {
                throw Exception("Dummy exception, log exported from GUI")
            } catch (e: Exception) {
                crashReport = CrashReport(e, isDummy = true)
            }

            dialogFactory.createFileChooser(
                visualizer.frame,
                DialogFactory.FileChooser.Mode.SAVE_FILE_SELECT,
                CrashReport.defaultCrashFileName, FileFilters.logFileFilter
            ).addCloseListener { OPTION, selectedFile, _ ->
                if (OPTION == JFileChooser.APPROVE_OPTION) {
                    var path = selectedFile?.absolutePath ?: return@addCloseListener
                    if (path.endsWith(File.separator))
                        path = path.removeSuffix(File.separator)

                    crashReport.saveCrashReport(
                        File(
                            if (!path.endsWith(".log")) {
                                "$path.log"
                            } else path
                        )
                    )
                }
            }
        }

        mHelpMenu.add(helpExportLogs)

        mHelpMenu.addSeparator()

        val helpIAmA = JMenuItem("I am a...")
        helpIAmA.addActionListener { dialogFactory.createIAmA() }

        mHelpMenu.add(helpIAmA)

        if (desktop.isSupported(Desktop.Action.APP_ABOUT)) {
            desktop.setAboutHandler { dialogFactory.createAboutDialog() }
        } else {
            val helpAbout = JMenuItem("About")
            helpAbout.addActionListener { dialogFactory.createAboutDialog() }
            mHelpMenu.add(helpAbout)
        }

        add(mHelpMenu)
    }

    private fun refreshProjectMenu() {
        val javaEnabled = workspaceManager.workspaceConfig.javaCompilationEnabled
        workspClose.isEnabled = !workspaceManager.isDefaultWorkspace
        workspJavaCompileToggle.isSelected = javaEnabled
        workspCompile.isEnabled = javaEnabled && !pipelineManager.compiledPipelineManager.isBuildRunning

        // Rebuild Open Recent submenu
        openRecentMenu.removeAll()
        val validRecents = configManager.config.recentWorkspaces
            .map { File(it) }
            .filter { it.exists() && it.isDirectory }

        if (validRecents.isEmpty()) {
            openRecentMenu.isEnabled = false
        } else {
            openRecentMenu.isEnabled = true
            for (recentDir in validRecents) {
                val item = JMenuItem("${recentDir.name} (${recentDir.absolutePath})")
                item.addActionListener {
                    if (!workspaceManager.canCloseCurrentWorkspace()) return@addActionListener
                    onMainUpdate.once {
                        workspaceManager.workspaceFile = recentDir
                    }
                }
                openRecentMenu.add(item)
            }
            openRecentMenu.addSeparator()
            val clearRecent = JMenuItem("Clear Recent Projects")
            clearRecent.addActionListener {
                configManager.config.recentWorkspaces.clear()
                configManager.saveToFile()
            }
            openRecentMenu.add(clearRecent)
        }

        // Remove previously added dynamic plugin action items without touching legacy items
        for (comp in dynamicActionComponents) {
            mWorkspMenu.remove(comp)
        }
        dynamicActionComponents.clear()

        val actions = workspaceManager.registeredActions
        if (actions.isNotEmpty()) {
            val sep = JPopupMenu.Separator()
            mWorkspMenu.popupMenu.add(sep)
            dynamicActionComponents.add(sep)

            for (action in actions) {
                val item = JMenuItem(action.title, action.icon)
                item.isEnabled = runCatching { action.isEnabled() }.getOrDefault(false)
                item.addActionListener {
                    val fs = getOrCreateActionFs()
                    action.onAction(fs)
                }
                mWorkspMenu.add(item)
                dynamicActionComponents.add(item)
            }
        }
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
            scopeId = "desktop-project-actions",
            readOnlyPaths = setOf("eocvsim_workspace.json")
        )
        cachedActionFs = created
        cachedActionFsRoot = currentRoot
        return created
    }

    private fun closeCachedActionFs() {
        cachedActionFs?.close()
        cachedActionFs = null
        cachedActionFsRoot = null
    }

}
