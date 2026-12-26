/*
 * Copyright (c) 2021 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.workspace.util.template

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.serivesmejia.eocvsim.pipeline.compiled.PipelineStandardFileManager
import com.github.serivesmejia.eocvsim.workspace.util.WorkspaceTemplate
import org.deltacv.common.util.loggerForThis
import org.deltacv.eocvsim.plugin.api.WorkspaceConfigDraft
import org.deltacv.eocvsim.sandbox.nio.SandboxFileSystem
import java.io.IOException
import java.io.InputStream

object DefaultWorkspaceTemplate : WorkspaceTemplate() {

    val logger by loggerForThis()
    private val jsonMapper = ObjectMapper().writerWithDefaultPrettyPrinter()

    override val id: String = "default"
    override val name: String = "Java Project"
    override val description: String =
        "Lightweight Java project with instant ECJ compilation and VS Code autocompletion."

    private fun openTemplateZipResource(): InputStream? =
        javaClass.getResourceAsStream("/templates/default_workspace.zip")

    override fun extractTo(targetFs: SandboxFileSystem, config: WorkspaceConfigDraft): Boolean {
        val stream = openTemplateZipResource()
        if (stream == null) {
            logger.error("Could not find /templates/default_workspace.zip resource")
            return false
        }

        return try {
            logger.info("Extracting default template into project '${config.projectName}'")
            extractZipStream(stream, targetFs)
            writeVsCodeSettings(targetFs)
            logger.info("Successfully extracted template")
            true
        } catch (ex: IOException) {
            logger.warn("Failed to extract default workspace template", ex)
            false
        }
    }

    private fun writeVsCodeSettings(targetFs: SandboxFileSystem) {
        val settingsPath = ".vscode/settings.json"
        if (targetFs.exists(settingsPath)) return

        val jars = PipelineStandardFileManager.classpath
            .filter { it.isFile && it.name.endsWith(".jar", ignoreCase = true) }
            .map { it.absolutePath.replace('\\', '/') }
            .distinct()

        val payload = linkedMapOf(
            "java.project.sourcePaths" to listOf("."),
            "java.project.referencedLibraries" to jars
        )
        runCatching {
            targetFs.createDirectories(".vscode")
            targetFs.writeText(settingsPath, jsonMapper.writeValueAsString(payload))
        }.onFailure {
            logger.warn("Failed to write $settingsPath", it)
        }
    }

}
