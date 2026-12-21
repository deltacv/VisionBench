/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.eocvsim.plugin.api

import org.deltacv.eocvsim.plugin.EOCVSimPlugin
import org.deltacv.eocvsim.sandbox.nio.SandboxFileSystem
import java.io.File
import java.nio.file.Path
import javax.swing.Icon

/**
 * Per-plugin configuration block stored under `"plugins"` in `eocvsim_workspace.json`.
 *
 * Designed for generic JSON persistence so unknown/absent plugins keep their
 * configuration intact when a project is opened and re-saved.
 */
data class PluginWorkspaceConfig(
    var enabled: Boolean = true,
    val paths: MutableMap<String, String> = linkedMapOf(),
    val settings: MutableMap<String, Any?> = linkedMapOf()
) {
    companion object {
        private val DRIVE_PREFIX_REGEX = Regex("^[A-Za-z]:.*")

        /**
         * Validates that [relativePath] stays within the project directory without
         * host prefixes or parent traversal segments (`..`).
         */
        fun validateRelativePath(relativePath: String): String {
            val trimmed = relativePath.trim().replace('\\', '/')
            require(trimmed.isNotEmpty()) { "Relative path must not be blank" }
            require(!trimmed.startsWith("/") && !trimmed.startsWith("//")) {
                "Path must be relative to the project root: $relativePath"
            }
            require(!DRIVE_PREFIX_REGEX.matches(trimmed)) {
                "Host drive paths are not permitted: $relativePath"
            }
            val segments = trimmed.split('/')
            require(segments.none { it == ".." }) {
                "Parent traversal ('..') is not permitted in workspace config path: $relativePath"
            }
            return trimmed
        }
    }

    fun validatePaths() {
        for ((key, value) in paths) {
            require(key.isNotBlank()) { "Plugin path key must not be blank" }
            validateRelativePath(value)
        }
    }
}

/**
 * Mutable configuration draft passed to [WorkspaceTemplateDescriptor.extractTo]
 * when initializing a new project from a template.
 */
data class WorkspaceConfigDraft(
    var projectName: String = "",
    var javaCompilationEnabled: Boolean = true,
    var sourcesPath: String = ".",
    var resourcesPath: String = ".",
    val excludedPaths: MutableList<String> = mutableListOf(),
    val excludedFileExtensions: MutableList<String> = mutableListOf(),
    val pluginPaths: MutableMap<String, String> = linkedMapOf(),
    val pluginSettings: MutableMap<String, Any?> = linkedMapOf()
) {
    fun validate() {
        PluginWorkspaceConfig.validateRelativePath(sourcesPath)
        PluginWorkspaceConfig.validateRelativePath(resourcesPath)
        excludedPaths.forEach { PluginWorkspaceConfig.validateRelativePath(it) }
        pluginPaths.forEach { (key, path) ->
            require(key.isNotBlank()) { "Plugin path key must not be blank" }
            PluginWorkspaceConfig.validateRelativePath(path)
        }
    }
}

/**
 * Describes a project template available in the "New Project" dialog and [WorkspaceApi].
 *
 * Implementations must provide non-blank [id] and [name] values.
 */
abstract class WorkspaceTemplateDescriptor {
    abstract val id: String
    abstract val name: String
    abstract val description: String
    open val icon: Icon? = null

    /**
     * Extracts template files into [targetFs] and populates [config] if needed.
     *
     * @return `true` if extraction succeeded, `false` otherwise
     */
    abstract fun extractTo(targetFs: SandboxFileSystem, config: WorkspaceConfigDraft): Boolean
}

/**
 * Describes a contextual project action registered in the "Project" menu.
 */
data class WorkspaceActionDescriptor(
    val id: String,
    val title: String,
    val icon: Icon? = null,
    val isEnabled: () -> Boolean = { true },
    val onAction: (projectFs: SandboxFileSystem) -> Unit
) {
    init {
        require(id.isNotBlank()) { "WorkspaceActionDescriptor id must not be blank" }
        require(title.isNotBlank()) { "WorkspaceActionDescriptor title must not be blank" }
    }
}

/**
 * Guard consulted before closing or switching away from the active project
 * while [projectFs] is still open.
 */
fun interface WorkspaceCloseGuard {
    /**
     * @return `true` to allow closing/switching the project, `false` to abort
     */
    fun canClose(projectFs: SandboxFileSystem): Boolean
}

/**
 * Public API for inspecting, extending, and reacting to VisionBench projects/workspaces.
 *
 * Standard project file I/O uses a chroot-confined [SandboxFileSystem] ([projectFileSystem])
 * and does not require `SuperAccess`.
 *
 * Note: The initial project is already loaded before `EOCVSimPlugin.onEnable()` runs.
 * Plugins should read [projectFileSystem] during `onEnable()` to synchronize initial state
 * and attach to [onWorkspaceChangeHook] for subsequent project switches.
 */
abstract class WorkspaceApi(owner: EOCVSimPlugin) : Api(owner) {

    /** Sandbox filesystem confined to the active project directory (no SuperAccess required). */
    abstract val projectFileSystem: SandboxFileSystem

    /** Display name of the active project folder. */
    abstract val projectName: String

    /** Whether the active workspace is the internal default scratchpad. */
    abstract val isDefaultWorkspace: Boolean

    /** Whether runtime Java compilation is enabled for the active project. */
    abstract val javaCompilationEnabled: Boolean

    /** Relative path to Java sources declared in `eocvsim_workspace.json`. */
    abstract val sourcesRelativePath: String

    /** Relative path to resources declared in `eocvsim_workspace.json`. */
    abstract val resourcesRelativePath: String

    /** Excluded relative paths declared in `eocvsim_workspace.json`. */
    abstract val excludedRelativePaths: List<String>

    /** Excluded file extensions declared in `eocvsim_workspace.json`. */
    abstract val excludedFileExtensions: List<String>

    /**
     * External sandbox paths modified in the latest [onWorkspaceFilesChangeHook] batch
     * (excluding self-triggered mutations made by this plugin).
     */
    abstract val lastChangedPaths: List<Path>

    /** Fired whenever the active project changes. */
    abstract val onWorkspaceChangeHook: HookApi

    /** Fired when non-ignored project files change on disk (debounced, echo-suppressed). */
    abstract val onWorkspaceFilesChangeHook: HookApi

    /** All currently registered project templates. */
    abstract val registeredTemplates: List<WorkspaceTemplateDescriptor>

    /** All currently registered contextual project actions. */
    abstract val registeredActions: List<WorkspaceActionDescriptor>

    /** Returns the active project's configuration block for the owning plugin, if any. */
    abstract fun getPluginConfig(): PluginWorkspaceConfig?

    /** Atomically updates and persists the owning plugin's configuration block in `eocvsim_workspace.json`. */
    abstract fun updatePluginConfig(mutator: (PluginWorkspaceConfig) -> Unit)

    /** Adds an excluded relative path to `eocvsim_workspace.json` and saves it. */
    abstract fun addExcludedPath(relativePath: String)

    /** Adds an excluded file extension to `eocvsim_workspace.json` and saves it. */
    abstract fun addExcludedFileExtension(extension: String)

    /** Registers a project template for the "New Project" dialog. */
    abstract fun registerTemplate(template: WorkspaceTemplateDescriptor)

    /** Unregisters a previously registered project template by [templateId]. */
    abstract fun unregisterTemplate(templateId: String)

    /** Registers a contextual action shown in the "Project" menu. */
    abstract fun registerProjectAction(action: WorkspaceActionDescriptor)

    /** Unregisters a previously registered project action by [actionId]. */
    abstract fun unregisterProjectAction(actionId: String)

    /** Registers a guard consulted before closing or switching away from the active project. */
    abstract fun registerCloseGuard(guard: WorkspaceCloseGuard)

    /** Unregisters a previously registered close guard. */
    abstract fun unregisterCloseGuard(guard: WorkspaceCloseGuard)

    // =====================================================================
    // Privileged host-path operations (require SuperAccess)
    // =====================================================================

    /** Host directory of the active project. Requires `SuperAccess`. */
    abstract val workspaceFile: File

    /** Switches the active project to [folder]. Requires `SuperAccess`. */
    abstract fun setWorkspace(folder: File)

    /** Creates a new project at [folder] using [templateId]. Requires `SuperAccess`. */
    abstract fun createWorkspace(folder: File, templateId: String, onComplete: (Boolean) -> Unit = {})
}
