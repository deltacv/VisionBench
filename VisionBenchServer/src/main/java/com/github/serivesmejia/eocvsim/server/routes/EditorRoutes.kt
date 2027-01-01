/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.server.routes

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.serivesmejia.eocvsim.server.editor.ClasspathClassIndex
import com.github.serivesmejia.eocvsim.server.editor.EcjDiagnosticsRunner
import com.github.serivesmejia.eocvsim.server.editor.JavaCompletionProvider
import com.github.serivesmejia.eocvsim.workspace.WorkspaceManager
import io.javalin.Javalin
import org.deltacv.eocvsim.plugin.api.WebEditorOpenResult
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

/**
 * REST routes for browsing, editing, diagnosing, and autocompleting workspace files from the web editor.
 */
class EditorRoutes(
    private val mapper: ObjectMapper
) : ServerRoutes, KoinComponent {

    private val workspaceManager: WorkspaceManager by inject()

    private companion object {
        val IGNORED_DIRS = setOf(".git", ".gradle", ".idea", "build", "out", "bin")
        val TEXT_EXTENSIONS = setOf(
            "java", "kt", "gradle", "json", "xml", "md", "txt", "properties", "yml", "yaml", "paperproj"
        )
        const val MAX_EDITABLE_FILE_BYTES = 2L * 1024L * 1024L
    }

    override fun register(javalin: Javalin) {
        javalin.get("/api/editor/files") { ctx ->
            val root = workspaceManager.workspaceFile.canonicalFile
            val files = ArrayList<Map<String, Any>>()

            if (root.exists() && root.isDirectory) {
                root.walkTopDown()
                    .onEnter { dir -> dir == root || dir.name !in IGNORED_DIRS }
                    .filter { it.isFile }
                    .forEach { file ->
                        val ext = file.extension.lowercase()
                        if (ext in TEXT_EXTENSIONS) {
                            val rel = root.toPath().relativize(file.toPath()).toString().replace('\\', '/')
                            files.add(
                                mapOf(
                                    "path" to rel,
                                    "name" to file.name,
                                    "extension" to ext,
                                    "size" to file.length()
                                )
                            )
                        }
                    }
            }

            files.sortWith(
                compareBy<Map<String, Any>> { (it["extension"] as String) != "java" }
                    .thenBy { it["path"] as String }
            )

            ctx.json(
                mapOf(
                    "workspaceName" to workspaceManager.workspaceFile.name,
                    "isDefault" to workspaceManager.isDefaultWorkspace,
                    "javaCompilationEnabled" to workspaceManager.workspaceConfig.javaCompilationEnabled,
                    "files" to files
                )
            )
        }

        javalin.get("/api/editor/file") { ctx ->
            val relPath = ctx.queryParam("path")?.trim().orEmpty()
            val normalized = relPath.replace('\\', '/').trimStart('/')
            val target = resolveEditableFile(normalized, allowWorkspaceConfig = true) ?: run {
                ctx.status(400).json(mapOf("error" to "Invalid file path"))
                return@get
            }
            if (normalized == "eocvsim_workspace.json" && !target.exists()) {
                workspaceManager.ensureWorkspaceConfigFileExists()
            }
            if (!target.exists() || !target.isFile) {
                ctx.status(404).json(mapOf("error" to "File not found: $relPath"))
                return@get
            }
            if (target.length() > MAX_EDITABLE_FILE_BYTES) {
                ctx.status(413).json(mapOf("error" to "File exceeds maximum editable size"))
                return@get
            }

            val content = target.readText(StandardCharsets.UTF_8)
            ctx.json(
                mapOf(
                    "path" to relPath.replace('\\', '/').trimStart('/'),
                    "content" to content
                )
            )
        }

        javalin.put("/api/editor/file") { ctx ->
            val body = mapper.readTree(ctx.body())
            val relPath = body.get("path")?.asText()?.trim().orEmpty()
            val contentNode = body.get("content")
            if (relPath.isEmpty() || contentNode == null || !contentNode.isTextual) {
                ctx.status(400).json(mapOf("error" to "Both 'path' and 'content' are required"))
                return@put
            }

            val target = resolveEditableFile(relPath, allowWorkspaceConfig = true) ?: run {
                ctx.status(400).json(mapOf("error" to "Invalid file path"))
                return@put
            }

            target.parentFile?.mkdirs()
            target.writeText(contentNode.asText(), StandardCharsets.UTF_8)
            ctx.json(mapOf("ok" to true, "path" to relPath.replace('\\', '/').trimStart('/')))
        }

        javalin.post("/api/editor/file/create") { ctx ->
            val body = mapper.readTree(ctx.body())
            val rawPath = body.get("path")?.asText()?.trim().orEmpty()
            val customContent = body.get("content")?.asText()
            if (rawPath.isEmpty()) {
                ctx.status(400).json(mapOf("error" to "File path is required"))
                return@post
            }

            val normalized = rawPath.replace('\\', '/').trimStart('/')
            val target = resolveEditableFile(normalized) ?: run {
                ctx.status(400).json(mapOf("error" to "Invalid file path"))
                return@post
            }
            if (target.exists()) {
                ctx.status(409).json(mapOf("error" to "File already exists: $normalized"))
                return@post
            }

            val initialContent = customContent ?: if (normalized.endsWith(".java", ignoreCase = true)) {
                defaultPipelineTemplate(normalized)
            } else ""

            target.parentFile?.mkdirs()
            target.writeText(initialContent, StandardCharsets.UTF_8)
            ctx.json(mapOf("ok" to true, "path" to normalized, "content" to initialContent))
        }

        javalin.delete("/api/editor/file") { ctx ->
            val relPath = ctx.queryParam("path")?.trim().orEmpty()
            val target = resolveEditableFile(relPath) ?: run {
                ctx.status(400).json(mapOf("error" to "Invalid file path"))
                return@delete
            }
            if (!target.exists() || !target.isFile) {
                ctx.status(404).json(mapOf("error" to "File not found"))
                return@delete
            }
            target.delete()
            ctx.json(mapOf("ok" to true))
        }

        javalin.post("/api/editor/file/rename") { ctx ->
            val body = mapper.readTree(ctx.body())
            val fromRaw = body.get("fromPath")?.asText()?.trim().orEmpty()
            val toRaw = body.get("toPath")?.asText()?.trim().orEmpty()
            val fromNorm = fromRaw.replace('\\', '/').trimStart('/')
            val toNorm = toRaw.replace('\\', '/').trimStart('/')

            val fromFile = resolveEditableFile(fromNorm) ?: run {
                ctx.status(400).json(mapOf("error" to "Invalid source path"))
                return@post
            }
            val toFile = resolveEditableFile(toNorm) ?: run {
                ctx.status(400).json(mapOf("error" to "Invalid target path"))
                return@post
            }
            if (!fromFile.exists() || !fromFile.isFile) {
                ctx.status(404).json(mapOf("error" to "Source file not found: $fromNorm"))
                return@post
            }
            if (toFile.exists()) {
                ctx.status(409).json(mapOf("error" to "Target file already exists: $toNorm"))
                return@post
            }

            toFile.parentFile?.mkdirs()
            Files.move(fromFile.toPath(), toFile.toPath())
            ctx.json(mapOf("ok" to true, "fromPath" to fromNorm, "toPath" to toNorm))
        }

        javalin.post("/api/editor/diagnostics") { ctx ->
            val body = if (ctx.body().isNotBlank()) mapper.readTree(ctx.body()) else null
            val path = body?.get("path")?.asText()
            val content = body?.get("content")?.asText()
            val result = EcjDiagnosticsRunner.check(
                workspaceDir = workspaceManager.workspaceFile.canonicalFile,
                overridePath = path,
                overrideContent = content
            )
            ctx.json(result)
        }

        javalin.post("/api/editor/complete") { ctx ->
            val body = mapper.readTree(ctx.body())
            val path = body.get("path")?.asText().orEmpty()
            val content = body.get("content")?.asText().orEmpty()
            val line = body.get("line")?.asInt(1) ?: 1
            val column = body.get("column")?.asInt(1) ?: 1

            val items = JavaCompletionProvider.complete(
                content = content,
                line = line,
                column = column,
                workspaceDir = workspaceManager.workspaceFile.canonicalFile,
                filePath = path
            )
            ctx.json(mapOf("items" to items))
        }

        javalin.get("/api/editor/resolve-type") { ctx ->
            val name = ctx.queryParam("name")?.trim().orEmpty()
            val candidates = ClasspathClassIndex.findExactClass(
                simpleName = name,
                workspaceDir = workspaceManager.workspaceFile.canonicalFile
            )
            ctx.json(mapOf("candidates" to candidates))
        }

        javalin.get("/api/editor/file-handlers") { ctx ->
            val handlers = workspaceManager.registeredFileEditors
                .filter { it.onOpenWeb != null }
                .map { editor ->
                    mapOf(
                        "id" to editor.id,
                        "label" to editor.label,
                        "extensions" to editor.extensions.map { it.trimStart('.').lowercase() }
                    )
                }
            ctx.json(mapOf("handlers" to handlers))
        }

        javalin.post("/api/editor/file-handlers/open") { ctx ->
            val body = mapper.readTree(ctx.body())
            val relPath = body.get("path")?.asText()?.trim()?.replace('\\', '/')?.trimStart('/').orEmpty()
            if (relPath.isEmpty() || resolveSafeFile(relPath) == null) {
                ctx.status(400).json(mapOf("error" to "Invalid file path"))
                return@post
            }
            val editor = workspaceManager.findFileEditorForPath(relPath)
            if (editor == null) {
                ctx.status(404).json(mapOf("error" to "No interactive editor registered for $relPath"))
                return@post
            }
            val onOpenWeb = editor.onOpenWeb
            if (onOpenWeb == null) {
                ctx.status(501).json(mapOf("error" to "Interactive editor '${editor.label}' does not support web hosting"))
                return@post
            }
            when (val result = onOpenWeb(relPath)) {
                is WebEditorOpenResult.Failed -> {
                    ctx.status(500).json(mapOf("error" to result.message))
                }
                is WebEditorOpenResult.Ready -> {
                    ctx.json(
                        mapOf(
                            "ok" to true,
                            "id" to editor.id,
                            "label" to editor.label,
                            "basePath" to result.basePath,
                            "dirty" to (editor.isDirty?.invoke(relPath) ?: false),
                            "message" to result.message
                        )
                    )
                }
            }
        }

        javalin.get("/api/editor/file-handlers/dirty") { ctx ->
            val relPath = ctx.queryParam("path")?.trim()?.replace('\\', '/')?.trimStart('/').orEmpty()
            if (relPath.isEmpty() || resolveSafeFile(relPath) == null) {
                ctx.json(mapOf("dirty" to false))
                return@get
            }
            val editor = workspaceManager.findFileEditorForPath(relPath)
            ctx.json(mapOf("dirty" to (editor?.isDirty?.invoke(relPath) ?: false)))
        }

        javalin.post("/api/editor/file-handlers/save") { ctx ->
            val body = mapper.readTree(ctx.body())
            val relPath = body.get("path")?.asText()?.trim()?.replace('\\', '/')?.trimStart('/').orEmpty()
            if (relPath.isEmpty() || resolveSafeFile(relPath) == null) {
                ctx.status(400).json(mapOf("error" to "Invalid file path"))
                return@post
            }
            val editor = workspaceManager.findFileEditorForPath(relPath)
            if (editor == null) {
                ctx.status(404).json(mapOf("error" to "No interactive editor registered for $relPath"))
                return@post
            }
            val onSave = editor.onSave
            if (onSave == null) {
                ctx.status(400).json(mapOf("error" to "Interactive editor '${editor.label}' does not support saving"))
                return@post
            }
            val result = onSave(relPath)
            if (!result.success) {
                ctx.status(500).json(mapOf("error" to (result.message ?: "Failed to save $relPath")))
                return@post
            }
            ctx.json(mapOf("ok" to true, "message" to result.message))
        }

        javalin.post("/api/editor/file-handlers/discard") { ctx ->
            val body = if (ctx.body().isNotBlank()) mapper.readTree(ctx.body()) else null
            val relPath = body?.get("path")?.asText()?.trim()?.replace('\\', '/')?.trimStart('/').orEmpty()
            if (relPath.isNotEmpty() && resolveSafeFile(relPath) != null) {
                workspaceManager.findFileEditorForPath(relPath)?.onDiscard?.invoke(relPath)
            }
            ctx.json(mapOf("ok" to true))
        }

        javalin.post("/api/editor/file-handlers/close") { ctx ->
            val body = if (ctx.body().isNotBlank()) mapper.readTree(ctx.body()) else null
            val relPath = body?.get("path")?.asText()?.trim()?.replace('\\', '/')?.trimStart('/').orEmpty()
            if (relPath.isNotEmpty() && resolveSafeFile(relPath) != null) {
                workspaceManager.findFileEditorForPath(relPath)?.onClose?.invoke(relPath)
            }
            ctx.json(mapOf("ok" to true))
        }
    }

    private fun resolveEditableFile(relPath: String, allowWorkspaceConfig: Boolean = false): File? {
        val normalized = relPath.replace('\\', '/').trimStart('/')
        if (!allowWorkspaceConfig && normalized == "eocvsim_workspace.json") return null
        val segments = normalized.split('/')
        if (segments.any { it in IGNORED_DIRS }) return null
        val ext = normalized.substringAfterLast('.', "").lowercase()
        if (ext.isEmpty() || ext !in TEXT_EXTENSIONS) return null
        return resolveSafeFile(normalized)
    }

    private fun resolveSafeFile(relPath: String): File? {
        if (relPath.isBlank()) return null
        val root = workspaceManager.workspaceFile.canonicalFile
        val candidate = File(root, relPath).canonicalFile
        val rootPath = root.toPath()
        val candidatePath = candidate.toPath()
        if (!candidatePath.startsWith(rootPath) || candidatePath == rootPath) {
            return null
        }
        return candidate
    }

    private fun defaultPipelineTemplate(relPath: String): String {
        val fileName = relPath.substringAfterLast('/')
        val className = fileName.removeSuffix(".java").replace(Regex("[^A-Za-z0-9_]"), "_")
            .ifEmpty { "MyPipeline" }
        val pkg = inferPackageFromPath(relPath)
        val pkgHeader = if (pkg.isNotEmpty()) "package $pkg;\n\n" else ""
        return """${pkgHeader}import org.opencv.core.Mat;
import org.openftc.easyopencv.OpenCvPipeline;

public class $className extends OpenCvPipeline {

    @Override
    public Mat processFrame(Mat input) {
        return input;
    }
}
"""
    }

    private fun inferPackageFromPath(relPath: String): String {
        val dir = relPath.substringBeforeLast('/', "")
        if (dir.isEmpty()) return ""
        val markers = listOf("src/main/java/", "src/", "java/")
        for (marker in markers) {
            val idx = dir.indexOf(marker)
            if (idx >= 0) {
                return dir.substring(idx + marker.length).replace('/', '.')
            }
        }
        return dir.replace('/', '.')
    }
}
