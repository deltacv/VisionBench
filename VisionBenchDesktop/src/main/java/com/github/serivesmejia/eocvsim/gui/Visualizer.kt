/*
 * Copyright (c) 2021 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui

import com.formdev.flatlaf.FlatDarkLaf
import com.formdev.flatlaf.FlatLaf
import com.formdev.flatlaf.FlatLightLaf
import com.jthemedetecor.OsThemeDetector
import com.github.serivesmejia.eocvsim.BuildInfo
import com.github.serivesmejia.eocvsim.LifecycleSignal
import com.github.serivesmejia.eocvsim.LifecycleSignal.Destroy.Reason
import com.github.serivesmejia.eocvsim.config.ConfigManager
import com.github.serivesmejia.eocvsim.config.SimTheme
import com.github.serivesmejia.eocvsim.gui.component.CollapsiblePanelX
import com.github.serivesmejia.eocvsim.gui.component.ToastOverlay
import com.github.serivesmejia.eocvsim.gui.component.tuner.ColorPicker
import com.github.serivesmejia.eocvsim.gui.component.tuner.TunableFieldPanel
import com.github.serivesmejia.eocvsim.gui.component.visualizer.InputSourceDropTarget
import com.github.serivesmejia.eocvsim.gui.component.visualizer.ProjectHeaderBar
import com.github.serivesmejia.eocvsim.gui.component.visualizer.SidebarPanel
import com.github.serivesmejia.eocvsim.gui.component.visualizer.InitializingIndicatorPanel
import com.github.serivesmejia.eocvsim.gui.component.visualizer.SkikoCanvasTabPanel
import com.github.serivesmejia.eocvsim.gui.dialog.Output
import com.github.serivesmejia.eocvsim.gui.component.visualizer.TopMenuBar
import com.github.serivesmejia.eocvsim.gui.component.visualizer.opmode.OpModeSelectorPanel
import com.github.serivesmejia.eocvsim.gui.component.visualizer.opmode.SidebarOpModeTabPanel
import com.github.serivesmejia.eocvsim.gui.component.visualizer.pipeline.PipelineSelectorPanel
import com.github.serivesmejia.eocvsim.gui.component.visualizer.pipeline.SidebarPipelineTabPanel
import com.github.serivesmejia.eocvsim.gui.component.visualizer.pipeline.SourceSelectorPanel
import com.github.serivesmejia.eocvsim.input.InputSourceManager
import com.github.serivesmejia.eocvsim.output.RecordingManager
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.pipeline.compiled.PipelineCompiler
import com.github.serivesmejia.eocvsim.recovery.RecoveryManager
import com.github.serivesmejia.eocvsim.tuner.TunerManager
import com.github.serivesmejia.eocvsim.util.NotificationEvent
import com.github.serivesmejia.eocvsim.util.NotificationManager
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.util.orchestration.initDependency
import com.github.serivesmejia.eocvsim.util.orchestration.OrchestrableSubsystemBase
import com.github.serivesmejia.eocvsim.workspace.WorkspaceManager
import com.github.serivesmejia.eocvsim.workspace.util.VSCodeLauncher
import com.github.serivesmejia.eocvsim.workspace.util.template.GradleWorkspaceTemplate
import com.qualcomm.robotcore.eventloop.opmode.OpMode
import org.deltacv.eocvsim.plugin.api.CanvasEditorOpenResult
import org.deltacv.eocvsim.plugin.api.WorkspaceFileEditorDescriptor
import org.deltacv.eocvsim.plugin.api.WorkspaceTemplateDescriptor
import org.deltacv.common.pipeline.PipelineStatisticsCalculator
import org.deltacv.common.util.loggerForThis
import org.deltacv.vision.external.gui.SwingOpenCvViewport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import org.opencv.core.Size
import org.openftc.easyopencv.OpenCvViewport
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Insets
import java.awt.Taskbar
import java.util.concurrent.CancellationException
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import javax.swing.*

class Visualizer : OrchestrableSubsystemBase(), KoinComponent {

    val onMainUpdate: EventHandler by inject(named("onMainLoop"))
    private val engineInitFinished: EventHandler by inject(named("onInitFinished"))

    val lifecycleChannel: Channel<LifecycleSignal> by inject(named("lifecycle"))

    val pipelineManager: PipelineManager by inject()
    val inputSourceManager: InputSourceManager by inject()
    val configManager: ConfigManager by inject()

    init {
        initDependency<ConfigManager>()
    }
    val workspaceManager: WorkspaceManager by inject()
    val recoveryManager: RecoveryManager by inject()
    val notificationManager: NotificationManager by inject()
    val dialogFactory: DialogFactory by inject()
    val recordingManager: RecordingManager by inject()
    val tunerManager: TunerManager by inject()
    val pipelineStatisticsCalculator: PipelineStatisticsCalculator by inject()
    val scope: CoroutineScope by inject()

    val onInitFinished = EventHandler("OnVisualizerInitFinish")
    val onPluginGuiAttachment = EventHandler("OnPluginGuiAttachment")

    lateinit var frame: JFrame
        private set

    private val toastOverlay by lazy { ToastOverlay(frame) }

    val viewport: SwingOpenCvViewport by inject()

    lateinit var menuBar: TopMenuBar
        private set

    lateinit var tunerMenuPanel: JPanel
        private set

    lateinit var sidebarContainer: JPanel
        private set

    lateinit var projectHeaderBar: ProjectHeaderBar
        private set

    lateinit var sidebarPanel: SidebarPanel
        private set

    lateinit var sidebarPipelineTabPanel: SidebarPipelineTabPanel
        private set
    lateinit var sidebarOpModeTabPanel: SidebarOpModeTabPanel
        private set

    lateinit var pipelineSelectorPanel: PipelineSelectorPanel
        private set
    lateinit var sourceSelectorPanel: SourceSelectorPanel
        private set

    lateinit var opModeSelectorPanel: OpModeSelectorPanel
        private set

    lateinit var tunerCollapsible: CollapsiblePanelX
        private set

    lateinit var mainTabbedPane: JTabbedPane
        private set

    private var activeEditorPath: String? = null
    private var activeEditorDescriptor: WorkspaceFileEditorDescriptor? = null
    private var activeEditorPanel: SkikoCanvasTabPanel? = null
    private var activeEditorHostPanel: JPanel? = null
    private var activeEditorOpenToken = 0L
    private var suppressTabChangePrompt = false

    private var title = "VisionBench v" + BuildInfo.STANDARD_VERSION_STRING
    private var titleMsg = "No pipeline"
    private var beforeTitleMsg = ""

    private var osThemeListener: java.util.function.Consumer<Boolean>? = null

    lateinit var colorPicker: ColorPicker
        private set

    @Volatile
    var hasFinishedInitializing = false
        private set

    private val logger by loggerForThis()

    private val pipelineRenderHook =
        OpenCvViewport.RenderHook {
            canvas, onscreenWidth, onscreenHeight, scaleBmpPxToCanvasPx, scaleCanvasDensity, userContext ->
            if (pipelineManager.hasInitCurrentPipeline && userContext != null) {
                org.deltacv.vision.external.PipelineRenderHook.onDrawFrame(
                    canvas,
                    onscreenWidth,
                    onscreenHeight,
                    scaleBmpPxToCanvasPx,
                    scaleCanvasDensity,
                    userContext
                )
            }
        }

    override suspend fun init() = withContext(Dispatchers.Swing) {
        try {
            com.github.serivesmejia.eocvsim.gui.theme.Theme.fromSimTheme(configManager.config.simTheme).install()
        } catch (e: Exception) {
            logger.error("Failed to install theme ${configManager.config.simTheme.name}", e)
        }

        if (configManager.config.simTheme == SimTheme.System) {
            val listener = java.util.function.Consumer<Boolean> { isDark ->
                SwingUtilities.invokeLater {
                    if (isDark) FlatDarkLaf.setup() else FlatLightLaf.setup()
                    FlatLaf.updateUI()
                    Icons.setDark(isDark)
                    viewport.dark = isDark
                }
            }
            osThemeListener = listener
            runCatching { OsThemeDetector.getDetector().registerListener(listener) }
                .onFailure { logger.warn("Failed to register OS theme listener", it) }
        }

        Icons.setDark(FlatLaf.isLafDark())

        if (BuildInfo.IS_DEV) {
            title += "-dev "
        }

        // PluginOutput is only ever created once in the lifetime
        // of the software. It however does not show up right away
        // upon creation, as it simply attaches to the appropriate
        // EventHandler-s to show up whenever signaled to do so.
        dialogFactory.createPluginOutput()

        frame = JFrame()

        viewport.init()
        viewport.dark = FlatLaf.isLafDark()
        viewport.setFpsMeterEnabled(configManager.config.showFpsMeter)

        colorPicker = ColorPicker(viewport)

        val skiaPanel = viewport.skiaPanel()
        skiaPanel.layout = BorderLayout()

        menuBar = TopMenuBar()
        tunerMenuPanel = JPanel()

        projectHeaderBar = ProjectHeaderBar()
        sidebarPanel = SidebarPanel()

        sidebarPipelineTabPanel = SidebarPipelineTabPanel()
        pipelineSelectorPanel = sidebarPipelineTabPanel.pipelineSelectorPanel
        sourceSelectorPanel = sidebarPipelineTabPanel.sourceSelectorPanel

        sidebarOpModeTabPanel = SidebarOpModeTabPanel()
        opModeSelectorPanel = sidebarOpModeTabPanel.opModeSelectorPanel

        sidebarPanel.add("Pipeline", sidebarPipelineTabPanel)
        sidebarPanel.add("OpMode", sidebarOpModeTabPanel)

        sidebarContainer = JPanel().apply {
            layout = BorderLayout()
            border = BorderFactory.createMatteBorder(0, 1, 0, 0, UIManager.getColor("Separator.foreground"))
            add(projectHeaderBar, BorderLayout.NORTH)
            add(sidebarPanel, BorderLayout.CENTER)
        }

        frame.jMenuBar = menuBar

        frame.contentPane.dropTarget = InputSourceDropTarget()

        tunerCollapsible = CollapsiblePanelX("Variable Tuner", null, null).apply {
            contentPanel.layout = BoxLayout(contentPanel, BoxLayout.LINE_AXIS)
            isVisible = false
        }

        val tunerScrollPane = JScrollPane(tunerMenuPanel).apply {
            horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_ALWAYS
            verticalScrollBarPolicy = JScrollPane.VERTICAL_SCROLLBAR_NEVER
        }

        tunerCollapsible.contentPanel.add(tunerScrollPane)

        onPluginGuiAttachment.run()
        onPluginGuiAttachment.callRightAway = EventHandler.CallRightAway.InPlace

        val visualizerTabRoot = JPanel(BorderLayout()).apply {
            add(skiaPanel, BorderLayout.CENTER)
            add(tunerCollapsible, BorderLayout.SOUTH)
            add(sidebarContainer, BorderLayout.EAST)
        }

        mainTabbedPane = JTabbedPane().apply {
            tabLayoutPolicy = JTabbedPane.SCROLL_TAB_LAYOUT
            addTab("Visualizer", visualizerTabRoot)
        }

        mainTabbedPane.addChangeListener {
            if (suppressTabChangePrompt) return@addChangeListener
            val idx = mainTabbedPane.selectedIndex
            if (idx == 0) {
                if (activeEditorPath != null && !confirmSaveOrDiscardIfDirty()) {
                    suppressTabChangePrompt = true
                    mainTabbedPane.selectedIndex = 1
                    suppressTabChangePrompt = false
                    return@addChangeListener
                }
                if (pipelineManager.currentUnwrappedPipeline !is OpMode && pipelineManager.currentPipeline != null) {
                    runCatching { viewport.activate() }
                }
            } else if (idx == 1) {
                runCatching { viewport.deactivate() }
                activeEditorPanel?.requestRepaint()
                activeEditorPanel?.requestEditorFocus()
            }
        }

        frame.add(mainTabbedPane, BorderLayout.CENTER)

        frame.size = Dimension(780, 645)
        frame.minimumSize = frame.size
        frame.title = "VisionBench - No Pipeline"

        frame.defaultCloseOperation = JFrame.DO_NOTHING_ON_CLOSE

        frame.iconImages = listOf(
            EOCVSimIconLibrary.icoEOCVSim128.image,
            EOCVSimIconLibrary.icoEOCVSim64.image,
            EOCVSimIconLibrary.icoEOCVSim32.image,
            EOCVSimIconLibrary.icoEOCVSim16.image
        )

        if (Taskbar.isTaskbarSupported()) {
            val taskbar = Taskbar.getTaskbar()
            try {
                taskbar.iconImage = EOCVSimIconLibrary.icoEOCVSim128.image
            } catch (_: UnsupportedOperationException) {
                logger.warn("Setting the Taskbar icon image is not supported on this platform")
            } catch (_: SecurityException) {
                logger.warn("Setting the Taskbar icon image was not allowed by the security manager")
            }
        }

        frame.setLocationRelativeTo(null)
        frame.extendedState = JFrame.MAXIMIZED_BOTH

        frame.isVisible = true

        onInitFinished.run()
        onInitFinished.callRightAway = EventHandler.CallRightAway.InPlace
        engineInitFinished.run()
        engineInitFinished.callRightAway = EventHandler.CallRightAway.InPlace

        registerListeners()

        inputSourceManager.onInputSourceInitError {
            dialogFactory.createInformation(
                frame,
                "Error while loading source.", "Falling back to previous source.",
                "Operation failed"
            )
        }

        // Subscribe to initializer begin events so the UI can show a cancelable loading
        // dialog for slow initializations without the initializer knowing about the UI.
        val inputSourceInitializer: com.github.serivesmejia.eocvsim.input.InputSourceInitializer by inject()
        inputSourceInitializer.onInitBegin.attachPayload { session ->
            // Let listeners decide whether to show a dialog. We show it when the
            // session explicitly requested a dialog or when the source itself
            // signals a slow initialization.
            val shouldShow = session.hasSlowInitialization || (session.inputSource?.hasSlowInitialization == true)

            if (!shouldShow) return@attachPayload

            val dialog = dialogFactory.createInformation(
                frame,
                if (session.sourceName.isNullOrBlank()) "Opening source..." else "Opening ${session.sourceName}...",
                null,
                "Information",
                "Cancel"
            ) {
                session.cancelJob.cancel(CancellationException())
            }

            // Dispose dialog when the session finishes (success/failure/cancel/timeout)
            scope.launch {
                try {
                    session.resultSignal.await()
                } catch (_: Exception) {
                } finally {
                    dialog.dispose()
                }
            }
        }

        hasFinishedInitializing = true

        if (!PipelineCompiler.IS_USABLE) {
            compilerUnsupported()
        }

        setupSubscriptions()
    }

    private fun registerListeners() {

        frame.addWindowListener(object : WindowAdapter() {
            override fun windowClosing(e: WindowEvent) {
                if (!confirmAndCloseActiveEditor()) return
                if (!workspaceManager.canCloseCurrentWorkspace()) return
                lifecycleChannel.trySend(LifecycleSignal.Destroy(Reason.USER_REQUESTED))
            }
        })

        viewport.component.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (!colorPicker.isPicking) {
                    pipelineManager.callViewportTapped()
                }
            }
        })

        pipelineManager.onPipelineChange.attach { colorPicker.stopPicking() }
    }

    fun joinInit() {
        while (!hasFinishedInitializing) {
            Thread.onSpinWait()
        }
    }

    fun openWorkspaceFileEditor(relativePath: String) {
        val normalized = relativePath.trim().replace('\\', '/').trimStart('/')
        if (normalized.isEmpty()) return

        Output.closeIfOpen(onlyAutoOpened = true)

        val runOnEdt = Runnable {
            if (activeEditorPath == normalized && mainTabbedPane.tabCount > 1) {
                mainTabbedPane.selectedIndex = 1
                activeEditorPanel?.requestEditorFocus()
                return@Runnable
            }

            if (activeEditorPath != null && !confirmAndCloseActiveEditor()) {
                return@Runnable
            }

            val editor = workspaceManager.findFileEditorForPath(normalized)
            val onOpenCanvas = editor?.onOpenCanvas
            if (editor == null || onOpenCanvas == null) {
                JOptionPane.showMessageDialog(
                    frame,
                    "No desktop canvas editor is registered for '$normalized'.",
                    "Open Editor",
                    JOptionPane.INFORMATION_MESSAGE
                )
                return@Runnable
            }

            val requestToken = ++activeEditorOpenToken
            val indicator = InitializingIndicatorPanel()
            val hostPanel = JPanel(BorderLayout()).apply {
                background = Color(0x14, 0x14, 0x17)
                add(indicator, BorderLayout.CENTER)
            }

            activeEditorPath = normalized
            activeEditorDescriptor = editor
            activeEditorPanel = null
            activeEditorHostPanel = hostPanel

            val fileName = normalized.substringAfterLast('/')
            suppressTabChangePrompt = true
            try {
                mainTabbedPane.addTab(fileName, hostPanel)
                val tabIdx = mainTabbedPane.tabCount - 1
                mainTabbedPane.setTabComponentAt(tabIdx, createClosableTabHeader(fileName))
                mainTabbedPane.setToolTipTextAt(tabIdx, normalized)
                mainTabbedPane.selectedIndex = tabIdx
            } finally {
                suppressTabChangePrompt = false
            }

            runCatching { viewport.deactivate() }

            Thread({
                val result = runCatching { onOpenCanvas(normalized) }.getOrElse { err ->
                    CanvasEditorOpenResult.Failed(err.message ?: "Failed to open editor.")
                }

                SwingUtilities.invokeLater {
                    if (requestToken != activeEditorOpenToken ||
                        activeEditorPath != normalized ||
                        activeEditorHostPanel !== hostPanel
                    ) {
                        indicator.stop()
                        if (result is CanvasEditorOpenResult.Ready) {
                            runCatching { result.renderer.onDetach() }
                        }
                        return@invokeLater
                    }

                    indicator.stop()
                    when (result) {
                        is CanvasEditorOpenResult.Failed -> {
                            activeEditorPath = null
                            activeEditorDescriptor = null
                            activeEditorPanel = null
                            activeEditorHostPanel = null

                            suppressTabChangePrompt = true
                            try {
                                if (mainTabbedPane.tabCount > 1) {
                                    mainTabbedPane.removeTabAt(1)
                                }
                                mainTabbedPane.selectedIndex = 0
                            } finally {
                                suppressTabChangePrompt = false
                            }

                            if (pipelineManager.currentUnwrappedPipeline !is OpMode && pipelineManager.currentPipeline != null) {
                                runCatching { viewport.activate() }
                            }

                            JOptionPane.showMessageDialog(
                                frame,
                                result.message,
                                editor.label,
                                JOptionPane.ERROR_MESSAGE
                            )
                        }
                        is CanvasEditorOpenResult.Ready -> {
                            val panel = SkikoCanvasTabPanel(
                                renderer = result.renderer,
                                onCloseRequested = { confirmAndCloseActiveEditor() }
                            )
                            activeEditorPanel = panel
                            hostPanel.removeAll()
                            hostPanel.add(panel, BorderLayout.CENTER)
                            hostPanel.revalidate()
                            hostPanel.repaint()
                            panel.requestEditorFocus()
                        }
                    }
                }
            }, "CanvasEditor-Open").apply {
                isDaemon = true
                start()
            }
        }

        if (SwingUtilities.isEventDispatchThread()) {
            runOnEdt.run()
        } else {
            SwingUtilities.invokeLater(runOnEdt)
        }
    }

    private fun createClosableTabHeader(title: String): JPanel {
        val header = JPanel(FlowLayout(FlowLayout.LEFT, 6, 0)).apply {
            isOpaque = false
        }
        val selectTabOnClick = object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                val idx = mainTabbedPane.indexOfTabComponent(header)
                if (idx >= 0 && mainTabbedPane.selectedIndex != idx) {
                    mainTabbedPane.selectedIndex = idx
                }
            }
        }
        val label = JLabel(title).apply {
            addMouseListener(selectTabOnClick)
        }
        header.addMouseListener(selectTabOnClick)
        val closeBtn = JButton("×").apply {
            isFocusable = false
            isContentAreaFilled = false
            isBorderPainted = false
            margin = Insets(0, 4, 0, 4)
            font = font.deriveFont(Font.BOLD, 13f)
            toolTipText = "Close editor"
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            addMouseListener(object : MouseAdapter() {
                override fun mouseEntered(e: MouseEvent) {
                    foreground = Color(0xF8, 0x71, 0x71)
                }
                override fun mouseExited(e: MouseEvent) {
                    foreground = UIManager.getColor("Label.foreground")
                }
            })
            addActionListener {
                confirmAndCloseActiveEditor()
            }
        }
        header.add(label)
        header.add(closeBtn)
        return header
    }

    private fun confirmSaveOrDiscardIfDirty(): Boolean {
        val path = activeEditorPath ?: return true
        val editor = activeEditorDescriptor ?: return true
        val dirty = runCatching { editor.isDirty?.invoke(path) ?: false }.getOrDefault(false)
        if (!dirty) return true

        val fileName = path.substringAfterLast('/')
        val choice = JOptionPane.showOptionDialog(
            frame,
            "\"$fileName\" has unsaved changes. Save before continuing?",
            "Unsaved Changes",
            JOptionPane.YES_NO_CANCEL_OPTION,
            JOptionPane.WARNING_MESSAGE,
            null,
            arrayOf("Save", "Discard", "Cancel"),
            "Save"
        )

        return when (choice) {
            0 -> {
                val saveRes = runCatching { editor.onSave?.invoke(path) }.getOrNull()
                if (saveRes != null && !saveRes.success) {
                    JOptionPane.showMessageDialog(
                        frame,
                        saveRes.message ?: "Failed to save $fileName",
                        editor.label,
                        JOptionPane.ERROR_MESSAGE
                    )
                    false
                } else {
                    true
                }
            }
            1 -> {
                runCatching { editor.onDiscard?.invoke(path) }
                true
            }
            else -> false
        }
    }

    fun confirmAndCloseActiveEditor(): Boolean {
        val path = activeEditorPath ?: return true
        if (!confirmSaveOrDiscardIfDirty()) return false

        val editor = activeEditorDescriptor
        val panel = activeEditorPanel

        activeEditorOpenToken++
        activeEditorPath = null
        activeEditorDescriptor = null
        activeEditorPanel = null
        activeEditorHostPanel = null

        suppressTabChangePrompt = true
        try {
            if (mainTabbedPane.tabCount > 1) {
                mainTabbedPane.removeTabAt(1)
            }
            mainTabbedPane.selectedIndex = 0
        } finally {
            suppressTabChangePrompt = false
        }

        runCatching { editor?.onClose?.invoke(path) }
        runCatching { panel?.dispose() }
        if (pipelineManager.currentUnwrappedPipeline !is OpMode && pipelineManager.currentPipeline != null) {
            runCatching { viewport.activate() }
        }
        return true
    }

    override suspend fun destroy() {
        osThemeListener?.let { listener ->
            runCatching { OsThemeDetector.getDetector().removeListener(listener) }
            osThemeListener = null
        }
        SwingUtilities.invokeLater {
            runCatching { activeEditorPanel?.dispose() }
            activeEditorPanel = null
            frame.isVisible = false
            viewport.dispose()
            frame.dispose()
        }
    }

    private fun updateFrameTitle(title: String, titleMsg: String) {
        val fullTitle = "$title - $titleMsg"
        if (SwingUtilities.isEventDispatchThread()) {
            frame.title = fullTitle
        } else {
            SwingUtilities.invokeLater {
                frame.title = fullTitle
            }
        }
    }

    fun setTitleMessage(titleMsg: String) {
        this.titleMsg = titleMsg
        if (beforeTitleMsg != titleMsg) updateFrameTitle(title, titleMsg)
        beforeTitleMsg = titleMsg
    }

    private fun updateTitle() {
        val isBuildRunning = if (pipelineManager.compiledPipelineManager.isBuildRunning) "(Building)" else ""

        val workspaceMsg = if (workspaceManager.isDefaultWorkspace) {
            " - (Scratchpad - No Project) $isBuildRunning"
        } else {
            " - ${workspaceManager.workspaceFile.name} (${workspaceManager.workspaceFile.absolutePath}) $isBuildRunning"
        }

        val isPaused = if (pipelineManager.paused) " (Paused)" else ""
        val isRecording = if (recordingManager.isCurrentlyRecording()) " RECORDING" else ""

        val msg = isRecording + isPaused

        if (pipelineManager.currentPipeline == null) {
            setTitleMessage("No pipeline$msg${workspaceMsg}")
        } else {
            setTitleMessage("${pipelineManager.currentPipelineName}$msg${workspaceMsg}")
        }
    }

    private fun setupSubscriptions() {
        pipelineManager.onPipelineChange {
            colorPicker.stopPicking()

            if(pipelineManager.currentUnwrappedPipeline !is OpMode && pipelineManager.currentPipeline != null) {
                viewport.activate()
                viewport.setRenderHook(pipelineRenderHook)
            } else {
                viewport.deactivate()
                viewport.clearViewport()
            }
        }

        pipelineManager.onUpdate {
            if(pipelineManager.currentUnwrappedPipeline !is OpMode && pipelineManager.currentPipeline != null) {
                viewport.notifyStatistics(
                    pipelineStatisticsCalculator.avgFps,
                    pipelineStatisticsCalculator.avgPipelineTime,
                    pipelineStatisticsCalculator.avgOverheadTime
                )
            }

            updateTitle()
        }

        pipelineManager.onPipelineTimeout {
            dialogFactory.createInformation(
                frame,
                "Current pipeline took too long to ${pipelineManager.lastPipelineAction}",
                "Falling back to DefaultPipeline",
                "Operation failed"
            )
        }

        pipelineManager.onPipelineControlChange {
            if (pipelineManager.activeControlInfo != null) {
                Output.closeIfOpen(onlyAutoOpened = true)
            }
        }

        pipelineManager.onPipelineOutputRequested {
            if (activeEditorPath == null && pipelineManager.activeControlInfo == null) {
                dialogFactory.createPipelineOutput()
            }
        }

        pipelineManager.onPipelineIndexSelected {
            pipelineSelectorPanel.selectedIndex = pipelineManager.currentPipelineIndex
        }

        pipelineManager.compiledPipelineManager.onBuildStart {
            onMainUpdate.once {
                syncJavaCompileButtonsEnabled()
            }
        }

        pipelineManager.compiledPipelineManager.onBuildEnd {
            onMainUpdate.once {
                syncJavaCompileButtonsEnabled()
            }
        }

        workspaceManager.onWorkspaceChange {
            onMainUpdate.once {
                syncJavaCompileButtonsEnabled()
                projectHeaderBar.refresh()
                promptPendingRecoveriesIfAny()
            }
        }

        syncJavaCompileButtonsEnabled()

        notificationManager.onNotification.attachPayload { event ->
            val icon = org.deltacv.eocvsim.plugin.api.ApiIcon.fromId(event.iconId)
            SwingUtilities.invokeLater {
                if (event.kind == NotificationEvent.Kind.TOAST) {
                    toastOverlay.showToast(event.message, event.level, icon)
                } else {
                    val msgType = when (event.level) {
                        org.deltacv.eocvsim.plugin.api.NotificationLevel.ERROR -> JOptionPane.ERROR_MESSAGE
                        org.deltacv.eocvsim.plugin.api.NotificationLevel.WARNING -> JOptionPane.WARNING_MESSAGE
                        else -> JOptionPane.INFORMATION_MESSAGE
                    }
                    JOptionPane.showMessageDialog(
                        frame,
                        event.message,
                        event.title ?: "Notification",
                        msgType
                    )
                }
            }
        }

        pipelineManager.compiledPipelineManager.onBuildOutputRequested {
            if (!com.github.serivesmejia.eocvsim.gui.dialog.Output.isAlreadyOpened) {
                scope.launch(Dispatchers.Swing) {
                    dialogFactory.createBuildOutput()
                }
            }
        }

        pipelineManager.compiledPipelineManager.onCompilerUnsupported {
            onMainUpdate.once {
                compilerUnsupported()
            }
        }

        tunerManager.onTunableFieldsUpdated {
            updateTunerFields(tunerManager.fields.map { TunableFieldPanel(it) })
        }

        tunerManager.onReevaluateConfigs {
            for (component in tunerMenuPanel.components) {
                if (component is TunableFieldPanel) {
                    component.panelOptions?.reevaluateConfig()
                }
            }
        }
    }

    fun updateTunerFields(fields: List<TunableFieldPanel>) {
        tunerMenuPanel.removeAll()
        tunerMenuPanel.repaint()

        for (fieldPanel in fields) {
            tunerMenuPanel.add(fieldPanel)
            fieldPanel.showFieldPanel()
        }

        tunerCollapsible.isVisible = fields.isNotEmpty()
    }

    fun compilerUnsupported() {
        dialogFactory.createInformation(
            frame,
            "Runtime pipeline builds are not supported on this JVM",
            "For further info, check the VisionBench docs",
            "Operation failed"
        )
    }


    fun syncJavaCompileButtonsEnabled() {
        val enabled = workspaceManager.workspaceConfig.javaCompilationEnabled &&
            !pipelineManager.compiledPipelineManager.isBuildRunning
        SwingUtilities.invokeLater {
            menuBar.workspCompile.isEnabled = enabled
            menuBar.workspJavaCompileToggle.isSelected = workspaceManager.workspaceConfig.javaCompilationEnabled
            projectHeaderBar.syncBuildState()
        }
    }

    fun selectPipelinesWorkspace() {
        dialogFactory.createFileChooser(frame, DialogFactory.FileChooser.Mode.DIRECTORY_SELECT)
            .addCloseListener { option, selectedFile, _ ->
                if (option == JFileChooser.APPROVE_OPTION && selectedFile != null) {
                    if (!workspaceManager.canCloseCurrentWorkspace()) return@addCloseListener
                    if (!selectedFile.exists()) selectedFile.mkdirs()
                    onMainUpdate.once {
                        workspaceManager.workspaceFile = selectedFile
                    }
                }
            }
    }

    fun createProjectFromTemplate(targetFolder: java.io.File, template: WorkspaceTemplateDescriptor) {
        workspaceManager.createWorkspaceWithTemplateAsync(targetFolder, template.id) { ok ->
            if (!ok) {
                SwingUtilities.invokeLater {
                    dialogFactory.createInformation(
                        frame,
                        "Failed to create project '${targetFolder.name}'",
                        "Ensure the destination folder is empty and writable.",
                        "Project Creation Failed"
                    )
                }
                return@createWorkspaceWithTemplateAsync
            }

            if (template.id == "gradle") {
                SwingUtilities.invokeLater {
                    askOpenVSCode()
                }
            }
        }
    }

    fun createVSCodeWorkspace() {
        dialogFactory.createFileChooser(frame, DialogFactory.FileChooser.Mode.DIRECTORY_SELECT)
            .addCloseListener { option, selectedFile, _ ->
                if (option == JFileChooser.APPROVE_OPTION && selectedFile != null) {
                    if (!workspaceManager.canCloseCurrentWorkspace()) return@addCloseListener
                    if (!selectedFile.exists()) selectedFile.mkdirs()

                    if (selectedFile.isDirectory && (selectedFile.listFiles()?.size ?: 0) == 0) {
                        createProjectFromTemplate(selectedFile, GradleWorkspaceTemplate)
                    } else {
                        dialogFactory.createInformation(
                            frame,
                            "Cannot create Gradle project in non-empty folder",
                            "Please choose an empty directory.",
                            "Project Creation Failed"
                        )
                    }
                }
            }
    }

    fun askOpenVSCode() {
        dialogFactory.createYesOrNo(frame, "A new workspace was created. Do you want to open VS Code?", "") { result ->
            if (result == 0) {
                JOptionPane.showMessageDialog(
                    frame,
                    "After opening VS Code, you will need to install the Extension Pack for Java, for proper autocompletion support. Ensure you do so when asked by the editor!"
                )
                VSCodeLauncher.asyncLaunch(workspaceManager.workspaceFile, scope)

            }
        }
    }

    private var lastPromptedRecoverySig: String? = null

    private fun promptPendingRecoveriesIfAny() {
        val pending = recoveryManager.scanPending()
        if (pending.isEmpty()) {
            lastPromptedRecoverySig = null
            return
        }
        val sig = pending.joinToString("|") { it.id }
        if (sig == lastPromptedRecoverySig) return
        lastPromptedRecoverySig = sig

        SwingUtilities.invokeLater {
            val summary = pending.joinToString("\n") { "• ${it.label} (${it.originalPath})" }
            val choice = JOptionPane.showOptionDialog(
                frame,
                "Unsaved recovery snapshots were found for this workspace:\n\n$summary\n\nWould you like to recover them?",
                "Unsaved Recovery",
                JOptionPane.YES_NO_CANCEL_OPTION,
                JOptionPane.QUESTION_MESSAGE,
                null,
                arrayOf("Recover All", "Discard All", "Later"),
                "Recover All"
            )
            when (choice) {
                0 -> pending.forEach { recoveryManager.recover(it.id) }
                1 -> pending.forEach { recoveryManager.discard(it.id) }
            }
        }
    }
}

