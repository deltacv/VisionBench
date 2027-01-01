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
import com.github.serivesmejia.eocvsim.util.event.ParamEventHandler
import com.github.serivesmejia.eocvsim.util.io.FileWatcher
import com.github.serivesmejia.eocvsim.util.orchestration.OrchestrableSubsystemBase
import com.github.serivesmejia.eocvsim.util.orchestration.initDependency
import com.github.serivesmejia.eocvsim.workspace.config.WorkspaceConfig
import com.github.serivesmejia.eocvsim.workspace.config.WorkspaceConfigLoader
import com.github.serivesmejia.eocvsim.workspace.util.WorkspaceTemplate
import com.github.serivesmejia.eocvsim.workspace.util.template.DefaultWorkspaceTemplate
import com.github.serivesmejia.eocvsim.workspace.util.template.GradleWorkspaceTemplate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.deltacv.common.util.loggerForThis
import org.deltacv.eocvsim.plugin.api.PluginWorkspaceConfig
import org.deltacv.eocvsim.plugin.api.WorkspaceActionDescriptor
import org.deltacv.eocvsim.plugin.api.WorkspaceCloseGuard
import org.deltacv.eocvsim.plugin.api.WorkspaceConfigDraft
import org.deltacv.eocvsim.plugin.api.WorkspaceTemplateDescriptor
import org.deltacv.eocvsim.sandbox.nio.SandboxFileSystem
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import java.io.File
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/**
 * WorkspaceManager class to manage the user-defined workspace/project
 * and to handle the workspace configuration file (`eocvsim_workspace.json`).
 */
class WorkspaceManager : OrchestrableSubsystemBase(), KoinComponent {

    companion object {
        const val MAX_RECENT_WORKSPACES = 8
        private val BUILTIN_TEMPLATE_IDS = setOf("default", "gradle")
        private val IGNORED_WATCHER_DIR_NAMES = listOf(".git", ".gradle", "build", ".idea")
        private val IS_WINDOWS = System.getProperty("os.name", "")
            .lowercase(Locale.ROOT)
            .contains("win")
    }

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

    private data class RegisteredTemplateEntry(
        val descriptor: WorkspaceTemplateDescriptor,
        val ownerId: String?
    )

    private val templateEntries = CopyOnWriteArrayList<RegisteredTemplateEntry>().apply {
        add(RegisteredTemplateEntry(DefaultWorkspaceTemplate, null))
        add(RegisteredTemplateEntry(GradleWorkspaceTemplate, null))
    }

    private val actionEntries = CopyOnWriteArrayList<WorkspaceActionDescriptor>()
    private val closeGuardEntries = CopyOnWriteArrayList<WorkspaceCloseGuard>()

    private var isWorkspaceInitialized = false
    private val configLock = Any()

    private val actionOwners = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val pluginConfigSchemas = java.util.concurrent.ConcurrentHashMap<String, org.deltacv.eocvsim.plugin.api.ConfigSectionSchema>()
    private val fileEditorEntries = CopyOnWriteArrayList<org.deltacv.eocvsim.plugin.api.WorkspaceFileEditorDescriptor>()

    @Volatile
    private var fileEditorDirtyListener: ((String, Boolean) -> Unit)? = null

    val registeredTemplates: List<WorkspaceTemplateDescriptor>
        get() = templateEntries.map { it.descriptor }

    val registeredActions: List<WorkspaceActionDescriptor>
        get() = actionEntries.toList()

    val registeredPluginConfigSchemas: Map<String, org.deltacv.eocvsim.plugin.api.ConfigSectionSchema>
        get() = pluginConfigSchemas.toMap()

    val registeredFileEditors: List<org.deltacv.eocvsim.plugin.api.WorkspaceFileEditorDescriptor>
        get() = fileEditorEntries.toList()

    fun actionOwnerName(actionId: String): String? = actionOwners[actionId]

    val isDefaultWorkspace: Boolean
        get() = isDefaultWorkspaceFolder(workspaceFile)

    private val workspaceLock = Any()

    /**
     * The current workspace directory
     */
    var workspaceFile = File(".")
        set(value) {
            val changed: Boolean
            synchronized(workspaceLock) {
                val normalizedNew = value.toPath().toAbsolutePath().normalize()
                val normalizedOld = field.toPath().toAbsolutePath().normalize()
                changed = !isWorkspaceInitialized || normalizedNew != normalizedOld

                field = value
                isWorkspaceInitialized = true
                workspaceConfigLoader.workspaceFile = value

                // 1. Load or create WorkspaceConfig BEFORE watcher / events
                synchronized(configLock) {
                    cachedWorkspConfig = workspaceConfigLoader.loadWorkspaceConfig()
                    if (cachedWorkspConfig == null) {
                        cachedWorkspConfig = WorkspaceConfig()

                        if (workspaceConfigLoader.workspaceConfigFile.exists())
                            logger.warn("Recreating workspace config file, old one failed to parse")
                        else
                            logger.info("Creating workspace config file...")

                        workspaceConfigLoader.saveWorkspaceConfig(cachedWorkspConfig!!)
                    } else {
                        logger.info("Loaded workspace config successfully")
                    }
                }

                if (changed) {
                    configManager.config.workspacePath = value.absolutePath
                    updateRecentWorkspaces(value)
                    configManager.saveToFile()

                    logger.info("Set current workspace to ${value.absolutePath}")

                    restartFileWatcher()
                }
            }

            if (changed) {
                onWorkspaceChange.run()
            }
        }

    private var cachedWorkspConfig: WorkspaceConfig? = null

    /**
     * The current workspace configuration, automagically saved when set
     */
    var workspaceConfig: WorkspaceConfig
        set(value) {
            synchronized(configLock) {
                logger.info("Saving workspace config file of ${workspaceFile.absolutePath}")
                workspaceConfigLoader.saveWorkspaceConfig(value)
                cachedWorkspConfig = value
            }
        }
        get() {
            synchronized(configLock) {
                if (cachedWorkspConfig == null) {
                    workspaceConfigLoader.workspaceFile = workspaceFile
                    cachedWorkspConfig = workspaceConfigLoader.loadWorkspaceConfig() ?: WorkspaceConfig().also {
                        workspaceConfigLoader.saveWorkspaceConfig(it)
                    }
                } else if (!workspaceConfigLoader.workspaceConfigFile.exists()) {
                    workspaceConfigLoader.workspaceFile = workspaceFile
                    workspaceConfigLoader.saveWorkspaceConfig(cachedWorkspConfig!!)
                }
                return cachedWorkspConfig!!
            }
        }

    fun ensureWorkspaceConfigFileExists(): File {
        synchronized(configLock) {
            workspaceConfigLoader.workspaceFile = workspaceFile
            if (!workspaceConfigLoader.workspaceConfigFile.exists()) {
                val cfg = cachedWorkspConfig ?: WorkspaceConfig()
                cachedWorkspConfig = cfg
                workspaceConfigLoader.saveWorkspaceConfig(cfg)
                logger.info("Recreated missing eocvsim_workspace.json in ${workspaceFile.absolutePath}")
            }
            return workspaceConfigLoader.workspaceConfigFile
        }
    }

    /**
     * The relative path to the sources folder specified in the workspace configuration
     */
    val sourcesRelativePath get() = workspaceConfig.sourcesPath ?: "."

    /**
     * The absolute path to the sources folder specified in the workspace configuration
     */
    val sourcesAbsolutePath: Path get() = Paths.get(workspaceFile.absolutePath, sourcesRelativePath).normalize()

    /**
     * The relative path to the resources folder specified in the workspace configuration
     */
    val resourcesRelativePath get() = workspaceConfig.resourcesPath ?: "."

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
    val excludedAbsolutePaths: List<Path>
        get() = excludedRelativePaths.map {
            Paths.get(workspaceFile.absolutePath, it).normalize()
        }

    /**
     * The file extensions to exclude from the workspace
     */
    val excludedFileExtensions: ArrayList<String> get() = workspaceConfig.excludedFileExtensions

    /**
     * Absolute paths declared by plugins in `eocvsim_workspace.json` that should be
     * excluded from Java resource packaging and Java build triggers (unless overlapping `sourcesAbsolutePath`
     * or `resourcesAbsolutePath` at their root).
     */
    val pluginExcludedAbsolutePaths: List<Path>
        get() {
            val srcRoot = sourcesAbsolutePath.toAbsolutePath().normalize()
            val resRoot = resourcesAbsolutePath.toAbsolutePath().normalize()
            return workspaceConfig.plugins.values
                .flatMap { it.paths.values }
                .mapNotNull { rel ->
                    runCatching {
                        Paths.get(workspaceFile.absolutePath, rel).toAbsolutePath().normalize()
                    }.getOrNull()
                }
                .filter { pluginPath ->
                    !srcRoot.startsWith(pluginPath) && !resRoot.startsWith(pluginPath)
                }
                .distinct()
        }

    /**
     * The source files in the workspace, excluding the excluded paths
     */
    val sourceFiles: List<File>
        get() {
            val excluded = excludedAbsolutePaths.map { it.toAbsolutePath().normalize() }
            return SysUtil.filesUnder(sourcesAbsolutePath.toFile()) { file ->
                val norm = file.toPath().toAbsolutePath().normalize()
                file.name.endsWith(".java") && excluded.none { norm.startsWith(it) }
            }
        }

    /**
     * The resource files in the workspace, excluding the excluded paths, file extensions,
     * and plugin-managed directories.
     */
    val resourceFiles: List<File>
        get() {
            val excluded = excludedAbsolutePaths.map { it.toAbsolutePath().normalize() }
            val pluginExcluded = pluginExcludedAbsolutePaths
            return SysUtil.filesUnder(resourcesAbsolutePath.toFile()) { file ->
                val norm = file.toPath().toAbsolutePath().normalize()
                file.name.run {
                    !endsWith(".java") && !endsWith(".class") && this != "eocvsim_workspace.json"
                } && excluded.none {
                    norm.startsWith(it)
                } && pluginExcluded.none {
                    norm.startsWith(it)
                } && excludedFileExtensions.stream().noneMatch {
                    file.name.endsWith(".$it")
                }
            }
        }

    /**
     * Event handler to run code when the workspace changes
     */
    val onWorkspaceChange = EventHandler("WorkspaceManager-OnChange")

    /**
     * Event handler delivering debounced batches of changed paths in the active workspace
     */
    val onWorkspaceFilesChange = ParamEventHandler<Set<Path>>("WorkspaceManager-OnFilesChange")

    /**
     * File watcher to watch for changes in the workspace
     */
    lateinit var fileWatcher: FileWatcher
        private set

    override suspend fun init() {
        val file = params.initialWorkspace ?: File(configManager.config.workspacePath)

        workspaceFile = if (file.exists())
            file
        else
            CompiledPipelineManager.DEF_WORKSPACE_FOLDER
    }

    override suspend fun destroy() {
        stopFileWatcher()
    }

    fun stopFileWatcher() {
        if (::fileWatcher.isInitialized) {
            fileWatcher.stop()
        }
    }

    internal fun awaitFileWatcherReady(timeoutMs: Long = 5000L): Boolean =
        ::fileWatcher.isInitialized && fileWatcher.awaitReady(timeoutMs)

    private fun restartFileWatcher() {
        stopFileWatcher()

        val rootPath = workspaceFile.toPath().toAbsolutePath().normalize()
        val watchedDirs = listOf(
            rootPath,
            sourcesAbsolutePath.toAbsolutePath().normalize(),
            resourcesAbsolutePath.toAbsolutePath().normalize()
        ).distinct().map { it.toFile() }

        val excludedDirs = buildList {
            IGNORED_WATCHER_DIR_NAMES.forEach { add(rootPath.resolve(it).normalize()) }
            addAll(excludedAbsolutePaths.map { it.toAbsolutePath().normalize() })
        }.distinct()

        val watcher = FileWatcher(
            watchingDirectories = watchedDirs,
            watchingFileExtensions = null,
            name = "Workspace",
            excludedDirectories = excludedDirs,
            ignoredFileNames = setOf("eocvsim_workspace.json"),
            debounceMs = 200L
        )

        watcher.onPathsChange.attachPayload { paths ->
            onWorkspaceFilesChange.run(paths)

            if (workspaceConfig.javaCompilationEnabled && hasRelevantJavaOrResourceChange(paths)) {
                compiledPipelineManager.asyncBuild()
            }
        }

        fileWatcher = watcher
        fileWatcher.init()
    }

    private fun hasRelevantJavaOrResourceChange(paths: Set<Path>): Boolean {
        val srcRoot = sourcesAbsolutePath.toAbsolutePath().normalize()
        val resRoot = resourcesAbsolutePath.toAbsolutePath().normalize()
        val excluded = excludedAbsolutePaths.map { it.toAbsolutePath().normalize() }
        val pluginExcluded = pluginExcludedAbsolutePaths
        val excludedExts = excludedFileExtensions.map { it.trimStart('.').lowercase(Locale.ROOT) }.toSet()

        for (rawPath in paths) {
            val p = rawPath.toAbsolutePath().normalize()
            val fileName = p.fileName?.toString() ?: continue
            if (fileName == "eocvsim_workspace.json") continue
            if (excluded.any { p.startsWith(it) }) continue

            val isJava = fileName.endsWith(".java")
            if (isJava && p.startsWith(srcRoot)) {
                return true
            }

            if (!isJava && !fileName.endsWith(".class") && p.startsWith(resRoot)) {
                if (pluginExcluded.any { p.startsWith(it) }) continue
                val dot = fileName.lastIndexOf('.')
                val ext = if (dot != -1) fileName.substring(dot + 1).lowercase(Locale.ROOT) else ""
                if (ext.isNotEmpty() && ext in excludedExts) continue
                return true
            }
        }

        return false
    }

    private fun isDefaultWorkspaceFolder(folder: File): Boolean {
        val folderPath = runCatching { folder.canonicalFile.toPath().toAbsolutePath().normalize() }
            .getOrElse { folder.toPath().toAbsolutePath().normalize() }
        val defPath = runCatching { CompiledPipelineManager.DEF_WORKSPACE_FOLDER.canonicalFile.toPath().toAbsolutePath().normalize() }
            .getOrElse { CompiledPipelineManager.DEF_WORKSPACE_FOLDER.toPath().toAbsolutePath().normalize() }
        return folderPath == defPath
    }

    private fun updateRecentWorkspaces(folder: File) {
        if (isDefaultWorkspaceFolder(folder)) return
        val canonical = runCatching { folder.canonicalFile.absolutePath }.getOrElse { folder.absolutePath }
        val recent = configManager.config.recentWorkspaces
        recent.removeIf { existing ->
            val existingNorm = runCatching { File(existing).canonicalFile.absolutePath }.getOrElse { existing }
            if (IS_WINDOWS) existingNorm.equals(canonical, ignoreCase = true) else existingNorm == canonical
        }
        recent.add(0, canonical)
        while (recent.size > MAX_RECENT_WORKSPACES) {
            recent.removeAt(recent.size - 1)
        }
    }

    fun registerTemplate(template: WorkspaceTemplateDescriptor, ownerId: String? = null) {
        require(template.id.isNotBlank()) { "Template id must not be blank" }
        require(template.name.isNotBlank()) { "Template name must not be blank" }

        synchronized(templateEntries) {
            if (template.id in BUILTIN_TEMPLATE_IDS) {
                throw IllegalArgumentException("Cannot override built-in template '${template.id}'")
            }
            if (templateEntries.any { it.descriptor.id == template.id }) {
                throw IllegalArgumentException("Template id '${template.id}' is already registered")
            }
            templateEntries.add(RegisteredTemplateEntry(template, ownerId))
        }
    }

    fun unregisterTemplate(templateId: String) {
        if (templateId in BUILTIN_TEMPLATE_IDS) return
        synchronized(templateEntries) {
            templateEntries.removeIf { it.descriptor.id == templateId && it.ownerId != null }
        }
    }

    fun registerProjectAction(action: WorkspaceActionDescriptor, ownerName: String? = null) {
        require(action.id.isNotBlank()) { "Action id must not be blank" }
        require(action.title.isNotBlank()) { "Action title must not be blank" }

        synchronized(actionEntries) {
            if (actionEntries.any { it.id == action.id }) {
                throw IllegalArgumentException("Project action id '${action.id}' is already registered")
            }
            actionEntries.add(action)
            if (!ownerName.isNullOrBlank()) {
                actionOwners[action.id] = ownerName.trim()
            }
        }
    }

    fun unregisterProjectAction(actionId: String) {
        synchronized(actionEntries) {
            actionEntries.removeIf { it.id == actionId }
            actionOwners.remove(actionId)
        }
    }

    fun registerCloseGuard(guard: WorkspaceCloseGuard) {
        if (!closeGuardEntries.contains(guard)) {
            closeGuardEntries.add(guard)
        }
    }

    fun unregisterCloseGuard(guard: WorkspaceCloseGuard) {
        closeGuardEntries.remove(guard)
    }

    fun registerPluginConfigSchema(
        pluginId: String,
        schema: org.deltacv.eocvsim.plugin.api.ConfigSectionSchema
    ) {
        require(pluginId.isNotBlank()) { "Plugin id must not be blank" }
        pluginConfigSchemas[pluginId] = schema
    }

    fun unregisterPluginConfigSchema(pluginId: String) {
        pluginConfigSchemas.remove(pluginId)
    }

    fun registerFileEditor(editor: org.deltacv.eocvsim.plugin.api.WorkspaceFileEditorDescriptor) {
        require(editor.id.isNotBlank()) { "File editor id must not be blank" }
        require(editor.extensions.isNotEmpty()) { "File editor must declare at least one extension" }
        synchronized(fileEditorEntries) {
            fileEditorEntries.removeIf { it.id == editor.id }
            fileEditorEntries.add(editor)
        }
    }

    fun unregisterFileEditor(editorId: String) {
        synchronized(fileEditorEntries) {
            fileEditorEntries.removeIf { it.id == editorId }
        }
    }

    fun findFileEditorForPath(relativePath: String): org.deltacv.eocvsim.plugin.api.WorkspaceFileEditorDescriptor? {
        val ext = relativePath.substringAfterLast('.', "").lowercase()
        if (ext.isEmpty()) return null
        return fileEditorEntries.firstOrNull { desc ->
            desc.extensions.any { it.trimStart('.').lowercase() == ext }
        }
    }

    fun setFileEditorDirtyListener(listener: ((String, Boolean) -> Unit)?) {
        fileEditorDirtyListener = listener
    }

    fun notifyFileEditorDirtyChanged(relativePath: String, dirty: Boolean) {
        val normalized = relativePath.replace('\\', '/').trimStart('/')
        fileEditorDirtyListener?.invoke(normalized, dirty)
    }

    /**
     * Evaluates all registered [WorkspaceCloseGuard]s while the current project directory
     * is still active.
     */
    fun canCloseCurrentWorkspace(): Boolean {
        if (closeGuardEntries.isEmpty()) return true

        val fallbackFs = SandboxFileSystem.fromDirectory(
            workspaceFile.toPath(),
            "close-guard",
            readOnlyPaths = setOf("eocvsim_workspace.json")
        )
        return try {
            for (guard in closeGuardEntries) {
                val allowed = try {
                    guard.canClose(fallbackFs)
                } catch (e: Exception) {
                    logger.error("Uncaught exception in WorkspaceCloseGuard", e)
                    true
                }
                if (!allowed) return false
            }
            true
        } finally {
            fallbackFs.close()
        }
    }

    fun requestSetWorkspace(folder: File): Boolean {
        if (!canCloseCurrentWorkspace()) return false
        workspaceFile = folder
        return true
    }

    fun setJavaCompilationEnabled(enabled: Boolean) {
        val current = workspaceConfig
        if (current.javaCompilationEnabled == enabled) return
        current.javaCompilationEnabled = enabled
        workspaceConfig = current

        if (enabled) {
            compiledPipelineManager.asyncBuild()
        } else {
            compiledPipelineManager.handleJavaCompilationDisabled()
        }
    }

    fun updatePluginConfig(pluginId: String, mutator: (PluginWorkspaceConfig) -> Unit) {
        require(pluginId.isNotBlank()) { "Plugin id must not be blank" }
        synchronized(configLock) {
            val current = workspaceConfig
            val pluginConfig = current.plugins.getOrPut(pluginId) { PluginWorkspaceConfig() }
            mutator(pluginConfig)
            pluginConfig.validatePaths()
            workspaceConfig = current
        }
    }

    fun addExcludedPath(relativePath: String) {
        val clean = PluginWorkspaceConfig.validateRelativePath(relativePath)
        synchronized(configLock) {
            val current = workspaceConfig
            if (clean !in current.excludedPaths) {
                current.excludedPaths.add(clean)
                workspaceConfig = current
            }
        }
    }

    fun addExcludedFileExtension(extension: String) {
        val clean = extension.trim().trimStart('.').lowercase(Locale.ROOT)
        require(clean.isNotEmpty()) { "Excluded file extension must not be blank" }
        synchronized(configLock) {
            val current = workspaceConfig
            if (clean !in current.excludedFileExtensions) {
                current.excludedFileExtensions.add(clean)
                workspaceConfig = current
            }
        }
    }

    private fun extractTemplateToFolder(folder: File, templateId: String): Boolean {
        val entry = templateEntries.find { it.descriptor.id == templateId }
        if (entry == null) {
            logger.warn("Unknown workspace template id: '$templateId'")
            return false
        }

        if (folder.exists()) {
            if (!folder.isDirectory) return false
            val children = folder.listFiles()
            if (children != null && children.isNotEmpty()) return false
        } else if (!folder.mkdirs()) {
            return false
        }

        val draft = WorkspaceConfigDraft(projectName = folder.name)
        val targetFs = SandboxFileSystem.fromDirectory(folder.toPath(), "template-$templateId")
        val extracted = try {
            entry.descriptor.extractTo(targetFs, draft)
        } catch (e: Exception) {
            logger.error("Error extracting template '$templateId' into ${folder.absolutePath}", e)
            false
        } finally {
            targetFs.close()
        }

        if (!extracted) return false

        return try {
            draft.validate()

            val loader = WorkspaceConfigLoader(folder)
            val existingConfig = loader.loadWorkspaceConfig()
            val finalConfig = existingConfig ?: WorkspaceConfig()

            if (existingConfig == null) {
                finalConfig.javaCompilationEnabled = draft.javaCompilationEnabled
                finalConfig.sourcesPath = draft.sourcesPath
                finalConfig.resourcesPath = draft.resourcesPath
                finalConfig.excludedPaths.addAll(draft.excludedPaths)
                finalConfig.excludedFileExtensions.addAll(draft.excludedFileExtensions)
            } else {
                if (!draft.javaCompilationEnabled) {
                    finalConfig.javaCompilationEnabled = false
                }
                if (draft.sourcesPath != ".") finalConfig.sourcesPath = draft.sourcesPath
                if (draft.resourcesPath != ".") finalConfig.resourcesPath = draft.resourcesPath
                for (ex in draft.excludedPaths) {
                    if (ex !in finalConfig.excludedPaths) finalConfig.excludedPaths.add(ex)
                }
                for (ext in draft.excludedFileExtensions) {
                    if (ext !in finalConfig.excludedFileExtensions) finalConfig.excludedFileExtensions.add(ext)
                }
            }

            val pluginNamespace = entry.ownerId ?: templateId
            if (draft.pluginPaths.isNotEmpty() || draft.pluginSettings.isNotEmpty()) {
                val pluginCfg = finalConfig.plugins.getOrPut(pluginNamespace) { PluginWorkspaceConfig() }
                pluginCfg.paths.putAll(draft.pluginPaths)
                pluginCfg.settings.putAll(draft.pluginSettings)
                pluginCfg.validatePaths()
            }

            loader.saveWorkspaceConfig(finalConfig)
            true
        } catch (e: Exception) {
            logger.error("Failed to persist workspace config for template '$templateId'", e)
            false
        }
    }

    /**
     * Creates a new workspace in [folder] using the registered template identified by [templateId].
     */
    fun createWorkspaceWithTemplate(folder: File, templateId: String): Boolean {
        if (!extractTemplateToFolder(folder, templateId)) return false
        workspaceFile = folder
        return true
    }

    /**
     * Legacy overload accepting a [WorkspaceTemplate] directly.
     */
    fun createWorkspaceWithTemplate(folder: File, template: WorkspaceTemplate): Boolean {
        if (!folder.isDirectory) return false
        if (!template.extractToIfEmpty(folder)) return false

        workspaceFile = folder
        return true
    }

    /**
     * Creates a new workspace asynchronously using the registered template [templateId].
     */
    @JvmOverloads
    fun createWorkspaceWithTemplateAsync(
        folder: File,
        templateId: String,
        finishCallback: ((Boolean) -> Unit)? = null
    ) = scope.launch(Dispatchers.IO) {
        val ok = extractTemplateToFolder(folder, templateId)
        onMainLoop.once {
            if (ok) {
                workspaceFile = folder
            }
            finishCallback?.invoke(ok)
        }
    }

    /**
     * Legacy async overload accepting a [WorkspaceTemplate] directly.
     */
    @JvmOverloads
    fun createWorkspaceWithTemplateAsync(
        folder: File,
        template: WorkspaceTemplate,
        finishCallback: (() -> Unit)? = null
    ) = createWorkspaceWithTemplateAsync(folder, template.id) { ok ->
        if (ok) {
            finishCallback?.invoke()
        }
    }

    /**
     * Saves the current workspace configuration
     */
    fun saveCurrentConfig() {
        workspaceConfig = workspaceConfig
    }

    /**
     * Reloads the workspace configuration
     * @return the reloaded workspace configuration
     */
    fun reloadConfig(): WorkspaceConfig {
        synchronized(configLock) {
            cachedWorkspConfig = null
            return workspaceConfig
        }
    }

    @JvmField
    val onRecoveryChange = EventHandler("OnWorkspaceRecoveryChange")

    private val recoveryItemsByOwner = java.util.concurrent.ConcurrentHashMap<String, List<org.deltacv.eocvsim.plugin.api.WorkspaceRecoveryItem>>()

    val recoveryItems: List<org.deltacv.eocvsim.plugin.api.WorkspaceRecoveryItem>
        get() = recoveryItemsByOwner.values.flatten()

    fun setRecoveryItems(owner: String, items: List<org.deltacv.eocvsim.plugin.api.WorkspaceRecoveryItem>) {
        val stamped = items.map { it.copy(owner = owner) }
        if (stamped.isEmpty()) {
            recoveryItemsByOwner.remove(owner)
        } else {
            recoveryItemsByOwner[owner] = stamped
        }
        onRecoveryChange.run()
    }

    fun clearRecoveryItems(owner: String) {
        if (recoveryItemsByOwner.remove(owner) != null) {
            onRecoveryChange.run()
        }
    }

    fun recoverWorkspaceItems(ids: List<String>): Int {
        val idSet = ids.toSet()
        val targets = recoveryItems.filter { it.id in idSet }
        var recoveredCount = 0
        for (item in targets) {
            runCatching {
                item.onRecover()
                recoveredCount++
            }.onFailure {
                logger.warn("Failed to recover workspace item '${item.id}'", it)
            }
        }
        return recoveredCount
    }

    fun discardWorkspaceItems(ids: List<String>? = null): Int {
        val targets = if (ids == null) {
            recoveryItems
        } else {
            val idSet = ids.toSet()
            recoveryItems.filter { it.id in idSet }
        }
        var discardedCount = 0
        for (item in targets) {
            runCatching {
                item.onDiscard()
                discardedCount++
            }.onFailure {
                logger.warn("Failed to discard workspace recovery item '${item.id}'", it)
            }
        }
        return discardedCount
    }

}
