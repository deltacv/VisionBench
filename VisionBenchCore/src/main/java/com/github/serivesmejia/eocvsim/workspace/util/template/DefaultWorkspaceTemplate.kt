/*
 * Copyright (c) 2021 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.workspace.util.template

import com.github.serivesmejia.eocvsim.workspace.util.WorkspaceTemplate
import org.deltacv.common.util.loggerForThis
import org.deltacv.eocvsim.plugin.api.WorkspaceConfigDraft
import org.deltacv.eocvsim.sandbox.nio.SandboxFileSystem
import java.io.IOException
import java.io.InputStream

object DefaultWorkspaceTemplate : WorkspaceTemplate() {

    val logger by loggerForThis()

    override val id: String = "default"
    override val name: String = "Default Java Project"
    override val description: String =
        "Lightweight folder with OpenCV Java pipeline templates and instant live ECJ compilation."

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
            logger.info("Successfully extracted template")
            true
        } catch (ex: IOException) {
            logger.warn("Failed to extract default workspace template", ex)
            false
        }
    }

}
