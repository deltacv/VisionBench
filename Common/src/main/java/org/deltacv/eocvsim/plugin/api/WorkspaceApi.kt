/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.eocvsim.plugin.api

import org.deltacv.eocvsim.plugin.EOCVSimPlugin
import org.deltacv.eocvsim.sandbox.nio.SandboxFileSystem
import java.io.File
import java.nio.file.Path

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

    /** Registers a contextual action shown in the "Project" menu / Web UI. */
    abstract fun registerProjectAction(action: WorkspaceActionDescriptor)

    /** Unregisters a previously registered project action by [actionId]. */
    abstract fun unregisterProjectAction(actionId: String)

    /** Registers a guard consulted before closing or switching away from the active project. */
    abstract fun registerCloseGuard(guard: WorkspaceCloseGuard)

    /** Unregisters a previously registered close guard. */
    abstract fun unregisterCloseGuard(guard: WorkspaceCloseGuard)

    /** Registers UI schema metadata for the owning plugin's `eocvsim_workspace.json` section. */
    open fun registerConfigSchema(schema: ConfigSectionSchema) {}

    /** Unregisters any previously registered config schema for the owning plugin. */
    open fun unregisterConfigSchema() {}

    /** Registers an embedded interactive editor for specific file extensions in the web Code Editor. */
    open fun registerFileEditor(editor: WorkspaceFileEditorDescriptor) {}

    /** Unregisters a previously registered file editor by [editorId]. */
    open fun unregisterFileEditor(editorId: String) {}

    /** Notifies the host (e.g. web UI) that an interactive file editor's dirty/unsaved state changed. */
    open fun notifyFileEditorDirtyChanged(relativePath: String, dirty: Boolean) {}

    /** Publishes pending unsaved recovery items owned by this plugin for the active workspace. */
    open fun setRecoveryItems(items: List<WorkspaceRecoveryItem>) {}

    /** Clears all pending recovery items owned by this plugin. */
    open fun clearRecoveryItems() {}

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
