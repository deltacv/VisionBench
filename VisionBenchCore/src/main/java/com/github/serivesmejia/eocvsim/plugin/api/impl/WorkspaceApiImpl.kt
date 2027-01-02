/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.plugin.api.impl

import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.util.event.EventListenerId
import com.github.serivesmejia.eocvsim.workspace.WorkspaceManager
import org.deltacv.eocvsim.plugin.EOCVSimPlugin
import org.deltacv.eocvsim.plugin.api.ConfigSectionSchema
import org.deltacv.eocvsim.plugin.api.HookApi
import org.deltacv.eocvsim.plugin.api.PluginWorkspaceConfig
import org.deltacv.eocvsim.plugin.api.WorkspaceActionDescriptor
import org.deltacv.eocvsim.plugin.api.WorkspaceApi
import org.deltacv.eocvsim.plugin.api.WorkspaceCloseGuard
import org.deltacv.eocvsim.plugin.api.WorkspaceFileEditorDescriptor
import org.deltacv.eocvsim.plugin.api.WorkspaceTemplateDescriptor
import org.deltacv.eocvsim.plugin.exception.EOCVSimApiException
import org.deltacv.eocvsim.sandbox.nio.SandboxFileSystem
import java.io.File
import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

class WorkspaceApiImpl(
    owner: EOCVSimPlugin,
    val internalWorkspaceManager: WorkspaceManager
) : WorkspaceApi(owner) {

    companion object {
        // macOS JDK WatchService polls every ~2s (plus FileWatcher debounce), so keep a >=4s window
        private const val SELF_MUTATION_SUPPRESSION_MS = 4000L
        private const val MUTATION_TTL_MS = 5000L
        private val IS_WINDOWS = System.getProperty("os.name", "")
            .lowercase(Locale.ROOT)
            .contains("win")
    }

    private val pluginNamespace: String = runCatching {
        owner.context.loader.pluginInfo.namespace
    }.getOrElse {
        owner::class.java.packageName.ifBlank { owner::class.java.name }
    }

    private val fsLock = Any()
    private var _currentProjectFs: SandboxFileSystem? = null
    private val recentSelfMutations = ConcurrentHashMap<String, Long>()

    private val ownedTemplateIds = CopyOnWriteArrayList<String>()
    private val ownedActionIds = CopyOnWriteArrayList<String>()
    private val ownedFileEditorIds = CopyOnWriteArrayList<String>()
    private val ownedCloseGuards = CopyOnWriteArrayList<Pair<WorkspaceCloseGuard, WorkspaceCloseGuard>>()

    @Volatile
    private var _lastChangedPaths: List<Path> = emptyList()

    private val filteredFilesChangeHandler = EventHandler("WorkspaceApiFilesChange-$pluginNamespace")
    private val forwardedWorkspaceChangeHandler = EventHandler("WorkspaceApiChange-$pluginNamespace")

    private val workspaceChangeListenerId: EventListenerId =
        internalWorkspaceManager.onWorkspaceChange.attach {
            synchronized(fsLock) {
                _currentProjectFs?.close()
                _currentProjectFs = null
                recentSelfMutations.clear()
                _lastChangedPaths = emptyList()
            }
            if (!isDisabled) {
                forwardedWorkspaceChangeHandler.run()
            }
        }

    private val workspaceFilesChangeListenerId: EventListenerId =
        internalWorkspaceManager.onWorkspaceFilesChange.attachPayload { changedHostPaths ->
            if (isDisabled) return@attachPayload

            val now = System.currentTimeMillis()
            purgeExpiredMutations(now)

            val externalPaths = changedHostPaths.filter { hostPath ->
                val key = pathKey(hostPath)
                val selfTime = recentSelfMutations[key]
                selfTime == null || (now - selfTime) > SELF_MUTATION_SUPPRESSION_MS
            }

            if (externalPaths.isEmpty()) return@attachPayload

            val fs = synchronized(fsLock) {
                if (isDisabled) return@attachPayload
                getOrCreateProjectFsLocked()
            }

            val mapped = externalPaths.mapNotNull { fs.relativizeFromHost(it) }
            if (mapped.isNotEmpty()) {
                _lastChangedPaths = mapped
                filteredFilesChangeHandler.run()
            }
        }

    override val projectFileSystem: SandboxFileSystem by liveApiField {
        synchronized(fsLock) {
            getOrCreateProjectFsLocked()
        }
    }

    override val projectName: String by liveApiField {
        internalWorkspaceManager.workspaceFile.name
    }

    override val isDefaultWorkspace: Boolean by liveApiField {
        internalWorkspaceManager.isDefaultWorkspace
    }

    override val javaCompilationEnabled: Boolean by liveApiField {
        internalWorkspaceManager.workspaceConfig.javaCompilationEnabled
    }

    override val sourcesRelativePath: String by liveApiField {
        internalWorkspaceManager.sourcesRelativePath
    }

    override val resourcesRelativePath: String by liveApiField {
        internalWorkspaceManager.resourcesRelativePath
    }

    override val excludedRelativePaths: List<String> by liveApiField {
        internalWorkspaceManager.excludedRelativePaths.toList()
    }

    override val excludedFileExtensions: List<String> by liveApiField {
        internalWorkspaceManager.excludedFileExtensions.toList()
    }

    override val lastChangedPaths: List<Path> by liveApiField {
        _lastChangedPaths
    }

    override val onWorkspaceChangeHook: HookApi by apiField {
        EventHandlerHookApiImpl(owner, forwardedWorkspaceChangeHandler)
    }

    override val onWorkspaceFilesChangeHook: HookApi by apiField {
        EventHandlerHookApiImpl(owner, filteredFilesChangeHandler)
    }

    override val registeredTemplates: List<WorkspaceTemplateDescriptor> by liveApiField {
        internalWorkspaceManager.registeredTemplates
    }

    override val registeredActions: List<WorkspaceActionDescriptor> by liveApiField {
        internalWorkspaceManager.registeredActions
    }

    override fun getPluginConfig(): PluginWorkspaceConfig? = apiImpl {
        val cfg = internalWorkspaceManager.workspaceConfig.plugins[pluginNamespace] ?: return@apiImpl null
        PluginWorkspaceConfig(
            enabled = cfg.enabled,
            paths = LinkedHashMap(cfg.paths),
            settings = LinkedHashMap(cfg.settings)
        )
    }

    override fun updatePluginConfig(mutator: (PluginWorkspaceConfig) -> Unit) = apiImpl {
        internalWorkspaceManager.updatePluginConfig(pluginNamespace, mutator)
    }

    override fun addExcludedPath(relativePath: String) = apiImpl {
        internalWorkspaceManager.addExcludedPath(relativePath)
    }

    override fun addExcludedFileExtension(extension: String) = apiImpl {
        internalWorkspaceManager.addExcludedFileExtension(extension)
    }

    override fun registerTemplate(template: WorkspaceTemplateDescriptor) = apiImpl {
        internalWorkspaceManager.registerTemplate(template, pluginNamespace)
        if (!ownedTemplateIds.contains(template.id)) {
            ownedTemplateIds.add(template.id)
        }
        Unit
    }

    override fun unregisterTemplate(templateId: String) = apiImpl {
        if (ownedTemplateIds.remove(templateId)) {
            internalWorkspaceManager.unregisterTemplate(templateId)
        }
        Unit
    }

    override fun registerProjectAction(action: WorkspaceActionDescriptor) = apiImpl {
        val ownerName = runCatching { owner.context.loader.pluginInfo.name }.getOrNull()
        internalWorkspaceManager.registerProjectAction(action, ownerName)
        if (!ownedActionIds.contains(action.id)) {
            ownedActionIds.add(action.id)
        }
        Unit
    }

    override fun unregisterProjectAction(actionId: String) = apiImpl {
        if (ownedActionIds.remove(actionId)) {
            internalWorkspaceManager.unregisterProjectAction(actionId)
        }
        Unit
    }

    override fun registerCloseGuard(guard: WorkspaceCloseGuard) = apiImpl {
        if (ownedCloseGuards.any { it.first === guard }) return@apiImpl
        val internalGuard = WorkspaceCloseGuard {
            val fs = synchronized(fsLock) {
                if (isDisabled) return@WorkspaceCloseGuard true
                getOrCreateProjectFsLocked()
            }
            guard.canClose(fs)
        }
        ownedCloseGuards.add(guard to internalGuard)
        internalWorkspaceManager.registerCloseGuard(internalGuard)
    }

    override fun unregisterCloseGuard(guard: WorkspaceCloseGuard) = apiImpl {
        val pair = ownedCloseGuards.find { it.first === guard } ?: return@apiImpl
        ownedCloseGuards.remove(pair)
        internalWorkspaceManager.unregisterCloseGuard(pair.second)
    }

    override fun registerConfigSchema(schema: ConfigSectionSchema) = apiImpl {
        internalWorkspaceManager.registerPluginConfigSchema(pluginNamespace, schema)
    }

    override fun unregisterConfigSchema() = apiImpl {
        internalWorkspaceManager.unregisterPluginConfigSchema(pluginNamespace)
        internalWorkspaceManager.clearRecoveryItems(pluginNamespace)
    }

    override fun registerFileEditor(editor: WorkspaceFileEditorDescriptor) = apiImpl {
        internalWorkspaceManager.registerFileEditor(editor)
        if (!ownedFileEditorIds.contains(editor.id)) {
            ownedFileEditorIds.add(editor.id)
        }
        Unit
    }

    override fun unregisterFileEditor(editorId: String) = apiImpl {
        if (ownedFileEditorIds.remove(editorId)) {
            internalWorkspaceManager.unregisterFileEditor(editorId)
        }
        Unit
    }

    override fun notifyFileEditorDirtyChanged(relativePath: String, dirty: Boolean) = apiImpl {
        internalWorkspaceManager.notifyFileEditorDirtyChanged(relativePath, dirty)
    }

    override fun setRecoveryItems(items: List<org.deltacv.eocvsim.plugin.api.WorkspaceRecoveryItem>) = apiImpl {
        internalWorkspaceManager.setRecoveryItems(pluginNamespace, items)
    }

    override fun clearRecoveryItems() = apiImpl {
        internalWorkspaceManager.clearRecoveryItems(pluginNamespace)
    }

    // =====================================================================
    // Privileged host operations (require SuperAccess)
    // =====================================================================

    override val workspaceFile: File by liveApiField {
        requireSuperAccess("workspaceFile")
        internalWorkspaceManager.workspaceFile
    }

    override fun setWorkspace(folder: File) = apiImpl {
        requireSuperAccess("setWorkspace")
        internalWorkspaceManager.workspaceFile = folder
    }

    override fun createWorkspace(folder: File, templateId: String, onComplete: (Boolean) -> Unit) = apiImpl {
        requireSuperAccess("createWorkspace")
        internalWorkspaceManager.createWorkspaceWithTemplateAsync(folder, templateId, onComplete)
        Unit
    }

    override fun disableApi() {
        internalWorkspaceManager.onWorkspaceChange.removeListener(workspaceChangeListenerId)
        internalWorkspaceManager.onWorkspaceFilesChange.removeListener(workspaceFilesChangeListenerId)

        synchronized(fsLock) {
            _currentProjectFs?.close()
            _currentProjectFs = null
            recentSelfMutations.clear()
            _lastChangedPaths = emptyList()
        }

        for (templateId in ownedTemplateIds) {
            internalWorkspaceManager.unregisterTemplate(templateId)
        }
        ownedTemplateIds.clear()

        for (actionId in ownedActionIds) {
            internalWorkspaceManager.unregisterProjectAction(actionId)
        }
        ownedActionIds.clear()

        for (editorId in ownedFileEditorIds) {
            internalWorkspaceManager.unregisterFileEditor(editorId)
        }
        ownedFileEditorIds.clear()

        for ((_, internalGuard) in ownedCloseGuards) {
            internalWorkspaceManager.unregisterCloseGuard(internalGuard)
        }
        ownedCloseGuards.clear()

        internalWorkspaceManager.unregisterPluginConfigSchema(pluginNamespace)
        internalWorkspaceManager.clearRecoveryItems(pluginNamespace)
    }

    private fun getOrCreateProjectFsLocked(): SandboxFileSystem {
        val existing = _currentProjectFs
        if (existing != null && existing.isOpen) return existing

        val root = internalWorkspaceManager.workspaceFile.toPath().toAbsolutePath().normalize()
        val fs = SandboxFileSystem.fromDirectory(
            rootDirectory = root,
            scopeId = "project-$pluginNamespace",
            readOnlyPaths = setOf("eocvsim_workspace.json"),
            onMutate = { mutatedPath ->
                val now = System.currentTimeMillis()
                purgeExpiredMutations(now)
                recentSelfMutations[pathKey(mutatedPath)] = now
            }
        )
        _currentProjectFs = fs
        return fs
    }

    private fun pathKey(path: Path): String {
        val abs = path.toAbsolutePath().normalize()
        val resolved = if (java.nio.file.Files.exists(abs)) {
            runCatching { abs.toRealPath() }.getOrElse { abs }
        } else {
            abs
        }
        val normalized = resolved.toString()
        return if (IS_WINDOWS) normalized.lowercase(Locale.ROOT) else normalized
    }

    private fun purgeExpiredMutations(now: Long) {
        val iterator = recentSelfMutations.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (now - entry.value > MUTATION_TTL_MS) {
                iterator.remove()
            }
        }
    }

    private fun requireSuperAccess(operation: String) {
        val hasAccess = runCatching { owner.context.loader.hasSuperAccess }.getOrDefault(false)
        if (!hasAccess) {
            throw EOCVSimApiException(
                "Plugin '$ownerName' attempted '$operation', which requires SuperAccess.",
                this
            )
        }
    }
}
