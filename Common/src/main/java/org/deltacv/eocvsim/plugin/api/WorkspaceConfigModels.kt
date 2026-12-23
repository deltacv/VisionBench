/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.eocvsim.plugin.api

import org.deltacv.eocvsim.sandbox.nio.SandboxFileSystem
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
 * Guard consulted before closing or switching away from the active project
 * while [projectFs] is still open.
 */
fun interface WorkspaceCloseGuard {
    /**
     * @return `true` to allow closing/switching the project, `false` to abort
     */
    fun canClose(projectFs: SandboxFileSystem): Boolean
}
