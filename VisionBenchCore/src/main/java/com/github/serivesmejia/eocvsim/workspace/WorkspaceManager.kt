/*
 * Copyright (c) 2021 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.workspace

import com.github.serivesmejia.eocvsim.EOCVSim
import com.github.serivesmejia.eocvsim.config.ConfigManager
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.pipeline.compiled.CompiledPipelineManager
import com.github.serivesmejia.eocvsim.util.SysUtil
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.util.orchestration.initDependency
import com.github.serivesmejia.eocvsim.util.orchestration.OrchestrableSubsystemBase
import com.github.serivesmejia.eocvsim.util.io.FileWatcher
import com.github.serivesmejia.eocvsim.workspace.config.WorkspaceConfig
import com.github.serivesmejia.eocvsim.workspace.config.WorkspaceConfigLoader
import com.github.serivesmejia.eocvsim.workspace.util.WorkspaceTemplate
import org.deltacv.common.util.loggerForThis
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import java.io.File
import java.nio.file.Path
import java.nio.file.Paths

/**
 * WorkspaceManager class to manage the user-defined workspace
 * and to handle the workspace configuration file
 * Workspaces are a way to organize the user's pipelines and resources
 * to dynamically load them into the simulator on runtime
 * and to compile them into OpenCV pipelines on the fly as well.
 * New user code can be added to the workspace and the simulator
 * without the need to restart it. The workspace is defined by a
 * workspace configuration file, which is a JSON file that contains
 * the paths to the sources and resources folders, as well as the
 * excluded paths and file extensions, and the source files themselves
 * which are built using an embedded compiler and loaded with a custom
 * classloader.
 */
@OptIn(DelicateCoroutinesApi::class)
class WorkspaceManager : OrchestrableSubsystemBase(), KoinComponent {

    private val pipelineManager: PipelineManager by inject()
    private val compiledPipelineManager: CompiledPipelineManager by inject()
    private val configManager: ConfigManager by inject()

    init {
        initDependency<ConfigManager>()
    }
    private val params: EOCVSim.Parameters by inject()
    private val scope: CoroutineScope by inject()

    private val onMainLoop: EventHandler by inject(named("onMainLoop"))

    val logger by loggerForThis()

    /**
     * Workspace configuration loader to load and save the workspace configuration file
     */
    val workspaceConfigLoader by lazy { WorkspaceConfigLoader(workspaceFile) }

    /**
     * The current workspace file
     */
    var workspaceFile = File(".")
        set(value) {
            if (value != workspaceFile) {
                workspaceConfigLoader.workspaceFile = value

                configManager.config.workspacePath = value.absolutePath
                configManager.saveToFile()

                field = value

                logger.info("Set current workspace to ${value.absolutePath}")

                if (::fileWatcher.isInitialized)
                    fileWatcher.stop()

                fileWatcher = FileWatcher(
                    arrayListOf(
                        sourcesAbsolutePath.toFile(),
                        resourcesAbsolutePath.toFile()
                    ), null, "Workspace"
                )
                fileWatcher.init()

                onWorkspaceChange.run()
            }

            cachedWorkspConfig = workspaceConfigLoader.loadWorkspaceConfig()

            if (cachedWorkspConfig == null) {
                cachedWorkspConfig = WorkspaceConfig()

                if (workspaceConfigLoader.workspaceConfigFile.exists())
                    logger.warn("Recreating workspace config file, old one failed to parse")
                else
                    logger.info("Creating workspace config file...")

                workspaceConfigLoader.saveWorkspaceConfig(workspaceConfig)
            } else {
                logger.info("Loaded workspace config successfully")
            }
        }

    private var cachedWorkspConfig: WorkspaceConfig? = null

    /**
     * The current workspace configuration, automagically saved when set
     */
    var workspaceConfig: WorkspaceConfig
        set(value) {
            logger.info("Saving workspace config file of ${workspaceFile.absolutePath}")
            workspaceConfigLoader.saveWorkspaceConfig(value)
            cachedWorkspConfig = value
        }
        get() {
            if (cachedWorkspConfig == null)
                ::workspaceFile.set(workspaceFile)

            return cachedWorkspConfig!!
        }

    /**
     * The relative path to the sources folder specified in the workspace configuration
     */
    val sourcesRelativePath get() = workspaceConfig.sourcesPath!!

    /**
     * The absolute path to the sources folder specified in the workspace configuration
     */
    val sourcesAbsolutePath: Path get() = Paths.get(workspaceFile.absolutePath, sourcesRelativePath).normalize()

    /**
     * The relative path to the resources folder specified in the workspace configuration
     */
    val resourcesRelativePath get() = workspaceConfig.resourcesPath!!

    /**
     * The absolute path to the resources folder specified in the workspace configuration
     */
    val resourcesAbsolutePath: Path get() = Paths.get(workspaceFile.absolutePath, resourcesRelativePath).normalize()

    /**
     * The relative paths to the excluded paths specified in the workspace configuration
     */
    val excludedRelativePaths: List<String> get() = workspaceConfig.excludedPaths

    /**
     * The absolute paths to the excluded paths specified in the workspace configuration
     */
    val excludedAbsolutePaths
        get() = excludedRelativePaths.map {
            Paths.get(workspaceFile.absolutePath, it).normalize()
        }

    /**
     * The file extensions to exclude from the workspace
     */
    val excludedFileExtensions: ArrayList<String> get() = workspaceConfig.excludedFileExtensions

    /**
     * The source files in the workspace, excluding the excluded paths and file extensions
     */
    val sourceFiles: List<File>
        get() = SysUtil.filesUnder(sourcesAbsolutePath.toFile()) { file ->
            file.name.endsWith(".java") && excludedAbsolutePaths.stream().noneMatch {
                file.startsWith(it.toFile().absolutePath)
            }
        }

    /**
     * The resource files in the workspace, excluding the excluded paths and file extensions
     */
    val resourceFiles: List<File>
        get() = SysUtil.filesUnder(resourcesAbsolutePath.toFile()) { file ->
            file.name.run {
                !endsWith(".java") && !endsWith(".class") && this != "eocvsim_workspace.json"
            } && excludedAbsolutePaths.stream().noneMatch {
                file.startsWith(it.toFile().absolutePath)
            } && excludedFileExtensions.stream().noneMatch {
                file.name.endsWith(".$it")
            }
        }

    /**
     * Event handler to run code when the workspace changes
     */
    val onWorkspaceChange = EventHandler("WorkspaceManager-OnChange")

    /**
     * File watcher to watch for changes in the workspace
     */
    lateinit var fileWatcher: FileWatcher
        private set

    /**
     * Initializes the workspace manager
     * To be called by the EOCVSim instance
     * Initializes the file watcher and the workspace configuration loader
     * and sets the workspace file to the initial workspace or the default one
     */
    override suspend fun init() {
        onWorkspaceChange {
            fileWatcher.onChange {
                pipelineManager.compiledPipelineManager.asyncBuild()
            }
        }

        val file = params.initialWorkspace ?: File(configManager.config.workspacePath)

        workspaceFile = if (file.exists())
            file
        else
            CompiledPipelineManager.DEF_WORKSPACE_FOLDER
    }



    override suspend fun destroy() {
        stopFileWatcher()
    }

    /**
     * Stops the current file watcher, if initialized
     */
    fun stopFileWatcher() {
        if (::fileWatcher.isInitialized) {
            fileWatcher.stop()
        }
    }

    /**
     * Creates a new workspace with the specified folder
     * from a template file bundled with the simulator
     * @param folder the folder to create the workspace in
     * @param template the workspace template to use
     * @param workspaceConfig the workspace configuration to use
     * @return true if the workspace was created successfully, false otherwise
     */
    fun createWorkspaceWithTemplate(folder: File, template: WorkspaceTemplate): Boolean {
        if (!folder.isDirectory) return false
        if (!template.extractToIfEmpty(folder)) return false

        workspaceFile = folder
        return true
    }

    /**
     * Creates a new workspace with the specified folder
     * from a template file bundled with the simulator
     * Runs asynchronously on a coroutine
     * @param folder the folder to create the workspace in
     */
    @JvmOverloads
    fun createWorkspaceWithTemplateAsync(
        folder: File,
        template: WorkspaceTemplate,
        finishCallback: (() -> Unit)? = null
    ) = scope.launch(Dispatchers.IO) {
        if (!folder.isDirectory) return@launch
        if (!template.extractToIfEmpty(folder)) return@launch

        onMainLoop.once {
            workspaceFile = folder
            if (finishCallback != null) finishCallback()

            compiledPipelineManager.asyncBuild()
        }
    }

    /**
     * Saves the current workspace configuration
     */
    fun saveCurrentConfig() {
        ::workspaceConfig.set(workspaceConfig)
    }

    /**
     * Reloads the workspace configuration
     * @return the reloaded workspace configuration
     */
    fun reloadConfig(): WorkspaceConfig {
        cachedWorkspConfig = null
        return workspaceConfig
    }

}

