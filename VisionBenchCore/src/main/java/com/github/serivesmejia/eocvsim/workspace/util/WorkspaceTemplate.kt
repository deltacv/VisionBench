/*
 * Copyright (c) 2021 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.workspace.util

import org.deltacv.common.util.loggerForThis
import org.deltacv.eocvsim.plugin.api.WorkspaceConfigDraft
import org.deltacv.eocvsim.plugin.api.WorkspaceTemplateDescriptor
import org.deltacv.eocvsim.sandbox.nio.SandboxFileSystem
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

abstract class WorkspaceTemplate : WorkspaceTemplateDescriptor() {

    fun extractToIfEmpty(folder: File): Boolean {
        val logger by loggerForThis()

        if (folder.isDirectory && (folder.listFiles()?.isEmpty() == true)) {
            return try {
                extractTo(folder)
            } catch (e: Exception) {
                logger.error("Error while extracting workspace template to $folder", e)
                false
            }
        }

        return false
    }

    open fun extractTo(folder: File): Boolean {
        if (!folder.isDirectory) return false
        return SandboxFileSystem.fromDirectory(folder.toPath(), "template-$id").use { targetFs ->
            extractTo(targetFs, WorkspaceConfigDraft(projectName = folder.name))
        }
    }

    protected fun extractZipStream(zipStream: InputStream, targetFs: SandboxFileSystem) {
        ZipInputStream(zipStream).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val entryName = entry.name.replace('\\', '/').trimStart('/')
                if (entryName.isNotEmpty()) {
                    if (entry.isDirectory) {
                        targetFs.createDirectories(entryName)
                    } else {
                        targetFs.writeBytes(entryName, zis.readBytes(), createParents = true)
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

}
