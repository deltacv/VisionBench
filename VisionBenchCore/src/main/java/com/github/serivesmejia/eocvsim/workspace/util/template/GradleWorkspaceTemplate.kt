/*
 * Copyright (c) 2021 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.workspace.util.template

import com.github.serivesmejia.eocvsim.BuildInfo
import com.github.serivesmejia.eocvsim.workspace.util.WorkspaceTemplate
import org.deltacv.common.util.loggerForThis
import org.deltacv.eocvsim.plugin.api.WorkspaceConfigDraft
import org.deltacv.eocvsim.sandbox.nio.SandboxFileSystem
import java.io.IOException
import java.io.InputStream

object GradleWorkspaceTemplate : WorkspaceTemplate() {

    val logger by loggerForThis()

    override val id: String = "gradle"
    override val name: String = "Gradle / VS Code Project"
    override val description: String =
        "Full Gradle project configured for VS Code or IntelliJ IDEA with Java autocompletion."

    private fun openTemplateZipResource(): InputStream? =
        javaClass.getResourceAsStream("/templates/gradle_workspace.zip")

    override fun extractTo(targetFs: SandboxFileSystem, config: WorkspaceConfigDraft): Boolean {
        val stream = openTemplateZipResource()
        if (stream == null) {
            logger.error("Could not find /templates/gradle_workspace.zip resource")
            return false
        }

        return try {
            logger.info("Extracting gradle template into project '${config.projectName}'")
            extractZipStream(stream, targetFs)
            reformatTemplate(targetFs, config.projectName.ifBlank { "VisionProject" })
            logger.info("Successfully extracted template")
            true
        } catch (ex: IOException) {
            logger.warn("Failed to extract gradle workspace template", ex)
            false
        }
    }

    private fun reformatTemplate(targetFs: SandboxFileSystem, projectName: String) {
        if (targetFs.exists("settings.gradle")) {
            val settingsContent = targetFs.readText("settings.gradle")
                .replace("\$workspace_name", projectName)
            targetFs.writeText("settings.gradle", settingsContent)
        }

        if (targetFs.exists("build.gradle")) {
            val buildGradleContents = targetFs.readText("build.gradle")
                .replace("\$eocvsim_version", BuildInfo.STANDARD_VERSION_STRING)
                .replace("\$opencv_version", BuildInfo.OPENCV_VERSION)
            targetFs.writeText("build.gradle", buildGradleContents)
        }
    }

}
