/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.server.routes

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.pipeline.compiled.CompiledPipelineManager
import com.github.serivesmejia.eocvsim.recovery.RecoveryManager
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.util.io.EOCVSimFolder
import com.github.serivesmejia.eocvsim.workspace.WorkspaceManager
import io.javalin.Javalin
import org.deltacv.eocvsim.plugin.api.WorkspaceActionField
import org.deltacv.eocvsim.plugin.api.WorkspaceActionInputs
import org.deltacv.eocvsim.plugin.api.WorkspaceActionResult
import org.deltacv.eocvsim.plugin.api.WorkspaceActionUploadedFile
import org.deltacv.eocvsim.plugin.api.ConfigFieldSchema
import org.deltacv.eocvsim.plugin.api.ConfigFieldType
import org.deltacv.eocvsim.plugin.api.ConfigPathPickerMode
import org.deltacv.eocvsim.sandbox.nio.SandboxFileSystem
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class WorkspaceRoutes(
    private val mapper: ObjectMapper,
    private val broadcastEvent: (String, Any) -> Unit
) : ServerRoutes, KoinComponent {

    private val pipelineManager: PipelineManager by inject()
    private val workspaceManager: WorkspaceManager by inject()
    private val recoveryManager: RecoveryManager by inject()
    private val onMainLoop: EventHandler by inject(named("onMainLoop"))

    private var cachedActionFs: SandboxFileSystem? = null
    private var cachedActionFsRoot: Path? = null

    private companion object {
        val EXPORT_IGNORED_DIRS = setOf(".git", ".gradle", ".idea", ".vscode", "build", "out", "bin")
    }

    override fun register(javalin: Javalin) {
        javalin.get("/api/workspace") { ctx ->
            ctx.json(buildWorkspacePayload())
        }

        javalin.get("/api/workspace/schema") { ctx ->
            ctx.json(buildWorkspaceSchemaPayload())
        }

        javalin.post("/api/workspace/create") { ctx ->
            val body = mapper.readTree(ctx.body())
            val rawName = body.get("name")?.asText()?.trim().orEmpty()
            val templateId = body.get("templateId")?.asText()?.trim().orEmpty()

            val safeName = sanitizeProjectName(rawName)
            if (safeName == null) {
                ctx.status(400).json(mapOf("error" to "Invalid project name"))
                return@post
            }
            if (templateId.isBlank() || workspaceManager.registeredTemplates.none { it.id == templateId }) {
                ctx.status(400).json(mapOf("error" to "Unknown project template: $templateId"))
                return@post
            }

            val targetDir = resolveProjectDir(safeName) ?: run {
                ctx.status(400).json(mapOf("error" to "Invalid project location"))
                return@post
            }
            if (targetDir.exists() && (targetDir.list()?.isNotEmpty() == true)) {
                ctx.status(409).json(mapOf("error" to "Project '$safeName' already exists"))
                return@post
            }

            val resultFuture = CompletableFuture<Boolean>()
            workspaceManager.createWorkspaceWithTemplateAsync(targetDir, templateId) { ok ->
                resultFuture.complete(ok)
            }

            val ok = runCatching { resultFuture.get(15, TimeUnit.SECONDS) }.getOrDefault(false)
            if (!ok) {
                ctx.status(500).json(mapOf("error" to "Failed to extract template '$templateId'"))
                return@post
            }

            ctx.json(mapOf("ok" to true, "workspace" to buildWorkspacePayload()))
        }

        javalin.post("/api/workspace/open") { ctx ->
            val body = mapper.readTree(ctx.body())
            val safeName = sanitizeProjectName(body.get("name")?.asText()?.trim().orEmpty())
            if (safeName == null) {
                ctx.status(400).json(mapOf("error" to "Valid project name is required"))
                return@post
            }

            val targetDir = resolveProjectDir(safeName)
            if (targetDir == null || !targetDir.exists() || !targetDir.isDirectory) {
                ctx.status(404).json(mapOf("error" to "Project not found: $safeName"))
                return@post
            }

            if (!workspaceManager.canCloseCurrentWorkspace()) {
                ctx.status(409).json(mapOf("error" to "Current project cannot be closed right now"))
                return@post
            }

            val done = CompletableFuture<Unit>()
            onMainLoop.once {
                workspaceManager.workspaceFile = targetDir
                done.complete(Unit)
            }
            done.get(10, TimeUnit.SECONDS)

            ctx.json(mapOf("ok" to true, "workspace" to buildWorkspacePayload()))
        }

        javalin.post("/api/workspace/close") { ctx ->
            if (!workspaceManager.canCloseCurrentWorkspace()) {
                ctx.status(409).json(mapOf("error" to "Current project cannot be closed right now"))
                return@post
            }

            val done = CompletableFuture<Unit>()
            onMainLoop.once {
                workspaceManager.workspaceFile = CompiledPipelineManager.DEF_WORKSPACE_FOLDER
                done.complete(Unit)
            }
            done.get(10, TimeUnit.SECONDS)

            ctx.json(mapOf("ok" to true, "workspace" to buildWorkspacePayload()))
        }

        javalin.get("/api/workspace/export") { ctx ->
            val requestedName = ctx.queryParam("name")?.trim().orEmpty()
            val projectDir = if (requestedName.isNotEmpty()) {
                val safeName = sanitizeProjectName(requestedName) ?: run {
                    ctx.status(400).json(mapOf("error" to "Invalid project name"))
                    return@get
                }
                resolveProjectDir(safeName)
            } else {
                if (workspaceManager.isDefaultWorkspace) {
                    ctx.status(400).json(mapOf("error" to "Cannot export Scratchpad; select or specify a project"))
                    return@get
                }
                workspaceManager.workspaceFile.canonicalFile
            }

            if (projectDir == null || !projectDir.exists() || !projectDir.isDirectory) {
                ctx.status(404).json(mapOf("error" to "Project not found"))
                return@get
            }

            val tempZip = Files.createTempFile("visionbench-export-", ".zip")
            try {
                zipProjectDirectory(projectDir, tempZip)
                val safeDownloadName = projectDir.name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "project" } + ".zip"
                ctx.contentType("application/zip")
                ctx.header("Content-Disposition", "attachment; filename=\"$safeDownloadName\"")
                Files.newInputStream(tempZip).use { it.copyTo(ctx.outputStream()) }
            } finally {
                runCatching { Files.deleteIfExists(tempZip) }
            }
        }

        javalin.post("/api/workspace/import") { ctx ->
            val uploaded = ctx.uploadedFile("file") ?: run {
                ctx.status(400).json(mapOf("error" to "Missing multipart 'file' (.zip)"))
                return@post
            }

            val requestedName = ctx.formParam("name")?.trim().orEmpty()
                .ifEmpty { uploaded.filename().removeSuffix(".zip").removeSuffix(".ZIP") }
            val safeName = sanitizeProjectName(requestedName)
            if (safeName == null) {
                ctx.status(400).json(mapOf("error" to "Invalid project name"))
                return@post
            }

            val targetDir = resolveProjectDir(safeName) ?: run {
                ctx.status(400).json(mapOf("error" to "Invalid project location"))
                return@post
            }
            if (targetDir.exists() && (targetDir.list()?.isNotEmpty() == true)) {
                ctx.status(409).json(mapOf("error" to "Project '$safeName' already exists"))
                return@post
            }

            try {
                targetDir.mkdirs()
                uploaded.content().use { input ->
                    extractZipSafely(input, targetDir)
                }
            } catch (e: Exception) {
                targetDir.deleteRecursively()
                ctx.status(400).json(mapOf("error" to (e.message ?: "Failed to import zip")))
                return@post
            }

            val openAfter = ctx.formParam("open")?.toBoolean() ?: true
            if (openAfter && workspaceManager.canCloseCurrentWorkspace()) {
                val done = CompletableFuture<Unit>()
                onMainLoop.once {
                    workspaceManager.workspaceFile = targetDir
                    done.complete(Unit)
                }
                done.get(10, TimeUnit.SECONDS)
            }

            ctx.json(mapOf("ok" to true, "name" to safeName, "workspace" to buildWorkspacePayload()))
        }

        javalin.post("/api/workspace/java-compilation") { ctx ->
            val body = mapper.readTree(ctx.body())
            if (!body.has("enabled")) {
                ctx.status(400).json(mapOf("error" to "Missing 'enabled' boolean"))
                return@post
            }
            val enabled = body.get("enabled").asBoolean()
            val done = CompletableFuture<Unit>()
            onMainLoop.once {
                workspaceManager.setJavaCompilationEnabled(enabled)
                done.complete(Unit)
            }
            done.get(5, TimeUnit.SECONDS)

            val payload = buildWorkspacePayload()
            broadcastEvent("workspaceUpdated", payload)
            ctx.json(mapOf("ok" to true, "workspace" to payload))
        }

        javalin.post("/api/workspace/action") { ctx ->
            val (actionId, inputsNode) = extractActionRequest(ctx, mapper)
            val action = workspaceManager.registeredActions.firstOrNull { it.id == actionId }
            if (action == null) {
                ctx.status(404).json(mapOf("error" to "Project action not found: $actionId"))
                return@post
            }
            if (!runCatching { action.isEnabled() }.getOrDefault(false)) {
                ctx.status(409).json(mapOf("error" to "Project action '$actionId' is currently disabled"))
                return@post
            }

            val fs = getOrCreateActionFs()
            if (action.fields.isEmpty() && action.onSubmit == null) {
                action.onAction(fs)
                broadcastEvent("workspaceUpdated", buildWorkspacePayload())
                ctx.json(mapOf("ok" to true))
                return@post
            }

            val (typedInputs, validationError) = parseAndValidateActionInputs(ctx, action.fields, inputsNode)
            if (validationError != null || typedInputs == null) {
                ctx.status(400).json(mapOf("error" to (validationError ?: "Invalid inputs")))
                return@post
            }

            val result = try {
                action.onSubmit?.invoke(fs, typedInputs) ?: run {
                    action.onAction(fs)
                    WorkspaceActionResult(true)
                }
            } catch (e: Exception) {
                ctx.status(500).json(mapOf("error" to (e.message ?: "Action failed")))
                return@post
            }

            if (result.refreshWorkspace) {
                broadcastEvent("workspaceUpdated", buildWorkspacePayload())
            }

            if (!result.success) {
                ctx.status(400).json(mapOf("ok" to false, "error" to (result.message ?: "Action failed")))
                return@post
            }

            ctx.json(mapOf("ok" to true, "message" to result.message, "openUrl" to result.openUrl))
        }

        javalin.post("/api/workspace/build") { ctx ->
            if (!workspaceManager.workspaceConfig.javaCompilationEnabled) {
                ctx.status(400).json(mapOf("error" to "Java compilation is disabled for the current project"))
                return@post
            }
            pipelineManager.compiledPipelineManager.asyncBuild()
            ctx.json(mapOf("ok" to true, "started" to true))
        }

        javalin.post("/api/workspace/recovery/recover") { ctx ->
            val body = mapper.readTree(ctx.body())
            val ids = body.get("ids")?.takeIf { it.isArray }?.map { it.asText() } ?: emptyList()
            val pending = recoveryManager.scanPending()
            val pendingIds = pending.mapTo(mutableSetOf()) { it.id }
            val targetDaemonIds = if (ids.isEmpty()) pendingIds.toList() else ids.filter { it in pendingIds }
            var recovered = 0
            for (id in targetDaemonIds) {
                if (recoveryManager.recover(id)) recovered++
            }
            recovered += workspaceManager.recoverWorkspaceItems(ids.filter { it !in pendingIds })
            val payload = buildWorkspacePayload()
            broadcastEvent("workspaceUpdated", payload)
            ctx.json(mapOf("ok" to true, "recovered" to recovered, "workspace" to payload))
        }

        javalin.post("/api/workspace/recovery/discard") { ctx ->
            val body = if (ctx.body().isBlank()) null else mapper.readTree(ctx.body())
            val ids = body?.get("ids")?.takeIf { it.isArray }?.map { it.asText() }
            val pending = recoveryManager.scanPending()
            val pendingIds = pending.mapTo(mutableSetOf()) { it.id }
            val targetDaemonIds = if (ids == null) pendingIds.toList() else ids.filter { it in pendingIds }
            var discarded = 0
            for (id in targetDaemonIds) {
                if (recoveryManager.discard(id)) discarded++
            }
            discarded += workspaceManager.discardWorkspaceItems(ids?.filter { it !in pendingIds })
            val payload = buildWorkspacePayload()
            broadcastEvent("workspaceUpdated", payload)
            ctx.json(mapOf("ok" to true, "discarded" to discarded, "workspace" to payload))
        }
    }

    fun buildWorkspacePayload(): Map<String, Any?> {
        val currentFile = workspaceManager.workspaceFile.canonicalFile
        val isDefault = workspaceManager.isDefaultWorkspace
        val cfg = workspaceManager.workspaceConfig

        val projectsDir = EOCVSimFolder.projectsFolder.apply { mkdirs() }.canonicalFile
        val projects = projectsDir.listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith(".") }
            ?.sortedBy { it.name.lowercase() }
            ?.map { dir ->
                mapOf(
                    "name" to dir.name,
                    "isActive" to (!isDefault && dir.canonicalFile == currentFile),
                    "hasConfig" to File(dir, "eocvsim_workspace.json").exists()
                )
            }
            ?: emptyList()

        val templates = workspaceManager.registeredTemplates.map { tpl ->
            mapOf(
                "id" to tpl.id,
                "name" to tpl.name,
                "description" to tpl.description
            )
        }

        val actions = workspaceManager.registeredActions.mapNotNull { act ->
            val enabled = runCatching { act.isEnabled() }.getOrDefault(false)
            if (!enabled) null
            else mapOf(
                "id" to act.id,
                "title" to act.title,
                "icon" to act.apiIcon?.id,
                "owner" to (workspaceManager.actionOwnerName(act.id) ?: "Plugins"),
                "description" to act.description,
                "submitLabel" to act.submitLabel,
                "confirmMessage" to act.confirmMessage,
                "destructive" to act.destructive,
                "fields" to serializeActionFields(act.fields)
            )
        }

        val daemonRecoveryItems = recoveryManager.scanPending().map { entry ->
            mapOf(
                "id" to entry.id,
                "label" to entry.label,
                "path" to entry.originalPath,
                "timestampMs" to entry.timestamp,
                "owner" to entry.ownerNamespace
            )
        }
        val seenIds = daemonRecoveryItems.mapTo(mutableSetOf()) { it["id"] as String }
        val legacyRecoveryItems = workspaceManager.recoveryItems
            .filter { it.id !in seenIds }
            .map { item ->
                mapOf(
                    "id" to item.id,
                    "label" to item.label,
                    "path" to item.path,
                    "timestampMs" to item.timestampMs,
                    "owner" to item.owner
                )
            }
        val recoveryItems = daemonRecoveryItems + legacyRecoveryItems

        return mapOf(
            "name" to if (isDefault) "Scratchpad (No Project)" else currentFile.name,
            "isDefault" to isDefault,
            "javaCompilationEnabled" to cfg.javaCompilationEnabled,
            "sourcesPath" to cfg.sourcesPath,
            "resourcesPath" to cfg.resourcesPath,
            "buildRunning" to pipelineManager.compiledPipelineManager.isBuildRunning,
            "projects" to projects,
            "templates" to templates,
            "actions" to actions,
            "recoveryItems" to recoveryItems
        )
    }

    private fun sanitizeProjectName(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "." || trimmed == "..") return null
        if (trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains("..")) return null
        if (trimmed.startsWith('.')) return null
        return trimmed
    }

    private fun resolveProjectDir(safeName: String): File? {
        val projectsRoot = EOCVSimFolder.projectsFolder.apply { mkdirs() }.canonicalFile
        val resolved = File(projectsRoot, safeName).canonicalFile
        val scratchpad = CompiledPipelineManager.DEF_WORKSPACE_FOLDER.canonicalFile
        if (!resolved.toPath().startsWith(projectsRoot.toPath()) || resolved == projectsRoot) return null
        if (resolved.toPath().startsWith(scratchpad.toPath())) return null
        return resolved
    }

    private fun zipProjectDirectory(rootDir: File, targetZip: java.nio.file.Path) {
        val rootPath = rootDir.canonicalFile.toPath()
        ZipOutputStream(Files.newOutputStream(targetZip)).use { zos ->
            Files.walk(rootPath).use { stream ->
                stream.forEach { path ->
                    if (path == rootPath) return@forEach
                    val rel = rootPath.relativize(path)
                    for (i in 0 until rel.nameCount) {
                        if (rel.getName(i).toString() in EXPORT_IGNORED_DIRS) return@forEach
                    }

                    val entryName = rel.toString().replace('\\', '/') + if (Files.isDirectory(path)) "/" else ""
                    if (Files.isDirectory(path)) {
                        zos.putNextEntry(ZipEntry(entryName))
                        zos.closeEntry()
                    } else if (Files.isRegularFile(path)) {
                        zos.putNextEntry(ZipEntry(entryName))
                        Files.copy(path, zos)
                        zos.closeEntry()
                    }
                }
            }
        }
    }

    private fun extractZipSafely(input: java.io.InputStream, targetDir: File) {
        val targetPath = targetDir.canonicalFile.toPath()
        val maxEntries = 5_000
        val maxTotalBytes = 256L * 1024L * 1024L
        var entryCount = 0
        var totalBytes = 0L
        val buffer = ByteArray(8192)

        ZipInputStream(input).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                entryCount++
                if (entryCount > maxEntries) {
                    throw IllegalArgumentException("Zip exceeds maximum entry count ($maxEntries)")
                }
                val entryName = entry.name.replace('\\', '/').trimStart('/')
                if (entryName.isNotEmpty()) {
                    val destPath = targetPath.resolve(entryName).normalize()
                    if (!destPath.startsWith(targetPath)) {
                        throw IllegalArgumentException("Unsafe zip entry: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        Files.createDirectories(destPath)
                    } else {
                        Files.createDirectories(destPath.parent)
                        Files.newOutputStream(destPath).use { out ->
                            while (true) {
                                val read = zis.read(buffer)
                                if (read <= 0) break
                                totalBytes += read
                                if (totalBytes > maxTotalBytes) {
                                    throw IllegalArgumentException("Zip exceeds maximum uncompressed size ($maxTotalBytes bytes)")
                                }
                                out.write(buffer, 0, read)
                            }
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        // Unwrap single top-level wrapper folder if eocvsim_workspace.json sits one level down
        val topEntries = targetDir.listFiles()?.filter { !it.name.startsWith("__MACOSX") } ?: emptyList()
        if (topEntries.size == 1 && topEntries[0].isDirectory && !File(targetDir, "eocvsim_workspace.json").exists()) {
            val nested = topEntries[0]
            if (File(nested, "eocvsim_workspace.json").exists()) {
                val staged = File(targetDir, ".unwrap_${System.nanoTime()}")
                if (nested.renameTo(staged)) {
                    staged.listFiles()?.forEach { child ->
                        val dest = File(targetDir, child.name)
                        if (!child.renameTo(dest)) {
                            child.copyRecursively(dest, overwrite = true)
                            child.deleteRecursively()
                        }
                    }
                    staged.deleteRecursively()
                }
            }
        }
    }

    private val actionFsLock = Any()

    private fun getOrCreateActionFs(): SandboxFileSystem = synchronized(actionFsLock) {
        val currentRoot = workspaceManager.workspaceFile.toPath().toAbsolutePath().normalize()
        val existing = cachedActionFs
        if (existing != null && existing.isOpen && cachedActionFsRoot == currentRoot) {
            return existing
        }
        existing?.close()
        val created = SandboxFileSystem.fromDirectory(
            rootDirectory = currentRoot,
            scopeId = "server-project-actions",
            readOnlyPaths = setOf("eocvsim_workspace.json")
        )
        cachedActionFs = created
        cachedActionFsRoot = currentRoot
        return created
    }

    private fun buildWorkspaceSchemaPayload(): Map<String, Any?> {
        val baseFields = listOf(
            ConfigFieldSchema(
                key = "javaCompilationEnabled",
                label = "Java Compilation",
                description = "Compile and hot-reload Java pipelines inside this workspace.",
                type = ConfigFieldType.BOOLEAN,
                defaultValue = true
            ),
            ConfigFieldSchema(
                key = "sourcesPath",
                label = "Sources Path",
                description = "Relative directory containing Java pipeline sources.",
                type = ConfigFieldType.STRING,
                defaultValue = ".",
                pathPicker = ConfigPathPickerMode.DIR
            ),
            ConfigFieldSchema(
                key = "resourcesPath",
                label = "Resources Path",
                description = "Relative directory for workspace resources.",
                type = ConfigFieldType.STRING,
                defaultValue = ".",
                pathPicker = ConfigPathPickerMode.DIR
            ),
            ConfigFieldSchema(
                key = "excludedPaths",
                label = "Excluded Paths",
                description = "Relative paths ignored during workspace indexing and compilation.",
                type = ConfigFieldType.STRING_LIST,
                defaultValue = emptyList<String>(),
                placeholder = "e.g. build/ or scratch/",
                pathPicker = ConfigPathPickerMode.ANY
            ),
            ConfigFieldSchema(
                key = "excludedFileExtensions",
                label = "Excluded File Extensions",
                description = "File extensions skipped by the workspace loader (without leading dot).",
                type = ConfigFieldType.STRING_LIST,
                defaultValue = emptyList<String>(),
                placeholder = "e.g. tmp, bak",
                stripLeadingDot = true
            )
        )

        val pluginSchemas = workspaceManager.registeredPluginConfigSchemas.mapValues { (_, s) ->
            mapOf(
                "title" to s.title,
                "description" to s.description,
                "fields" to s.fields.map(::serializeSchemaField),
                "pathFields" to s.pathFields.map(::serializeSchemaField),
                "settingFields" to s.settingFields.map(::serializeSchemaField)
            )
        }

        return mapOf(
            "title" to "Workspace Settings",
            "subtitle" to "Project configuration backed by eocvsim_workspace.json.",
            "hiddenKeys" to listOf("schemaVersion", "eocvSimVersion"),
            "fields" to baseFields.map(::serializeSchemaField),
            "pluginSchemas" to pluginSchemas
        )
    }

    private fun serializeSchemaField(f: ConfigFieldSchema): Map<String, Any?> = mapOf(
        "key" to f.key,
        "label" to f.label,
        "description" to f.description,
        "type" to when (f.type) {
            ConfigFieldType.BOOLEAN -> "boolean"
            ConfigFieldType.STRING -> "string"
            ConfigFieldType.NUMBER -> "number"
            ConfigFieldType.STRING_LIST -> "string[]"
        },
        "defaultValue" to f.defaultValue,
        "placeholder" to f.placeholder,
        "stripLeadingDot" to f.stripLeadingDot,
        "pathPicker" to when (f.pathPicker) {
            ConfigPathPickerMode.DIR -> "dir"
            ConfigPathPickerMode.ANY -> "any"
            null -> null
        }
    )
}

internal fun extractActionRequest(
    ctx: io.javalin.http.Context,
    mapper: ObjectMapper
): Pair<String, com.fasterxml.jackson.databind.JsonNode?> {
    val isMultipart = ctx.contentType()?.lowercase()?.startsWith("multipart/form-data") == true
    return if (isMultipart) {
        val actionId = ctx.formParam("id")?.trim().orEmpty()
        val rawInputs = ctx.formParam("inputs")?.trim().orEmpty()
        val inputsNode = if (rawInputs.isNotEmpty()) mapper.readTree(rawInputs) else null
        actionId to inputsNode
    } else {
        val body = mapper.readTree(ctx.body())
        val actionId = body.get("id")?.asText()?.trim().orEmpty()
        actionId to body.get("inputs")
    }
}

internal fun parseAndValidateActionInputs(
    ctx: io.javalin.http.Context,
    fields: List<WorkspaceActionField>,
    inputsNode: com.fasterxml.jackson.databind.JsonNode?
): Pair<WorkspaceActionInputs?, String?> {
    val parsedInputs = linkedMapOf<String, Any?>()
    for (field in fields) {
        val value: Any? = when (field) {
            is WorkspaceActionField.Text -> inputsNode?.get(field.id)?.asText()?.trim() ?: field.defaultValue
            is WorkspaceActionField.TextArea -> inputsNode?.get(field.id)?.asText() ?: field.defaultValue
            is WorkspaceActionField.Number -> {
                val node = inputsNode?.get(field.id)
                if (node == null || node.isNull) {
                    if (field.integerOnly) field.defaultValue.toInt() else field.defaultValue
                } else if (node.isNumber) {
                    if (field.integerOnly) node.asInt() else node.asDouble()
                } else {
                    val parsed = node.asText().trim().toDoubleOrNull()
                    if (parsed == null) null else if (field.integerOnly) parsed.toInt() else parsed
                }
            }
            is WorkspaceActionField.Select -> inputsNode?.get(field.id)?.asText()?.trim() ?: field.defaultValue
            is WorkspaceActionField.Checkbox -> {
                if (inputsNode != null && inputsNode.has(field.id)) inputsNode.get(field.id).asBoolean()
                else field.defaultValue
            }
            is WorkspaceActionField.FileUpload -> {
                ctx.uploadedFile(field.id)?.let {
                    WorkspaceActionUploadedFile(it.filename(), it.content().readAllBytes())
                }
            }
        }

        val validationError = field.validateValue(value)
        if (validationError != null) {
            return null to validationError
        }
        parsedInputs[field.id] = value
    }
    return WorkspaceActionInputs(parsedInputs) to null
}

internal fun serializeActionFields(fields: List<WorkspaceActionField>): List<Map<String, Any?>> =
    fields.map { f ->
        when (f) {
            is WorkspaceActionField.Text -> mapOf(
                "type" to "text",
                "id" to f.id,
                "label" to f.label,
                "required" to f.required,
                "placeholder" to f.placeholder,
                "defaultValue" to f.defaultValue,
                "minLength" to f.minLength,
                "maxLength" to f.maxLength
            )
            is WorkspaceActionField.TextArea -> mapOf(
                "type" to "textarea",
                "id" to f.id,
                "label" to f.label,
                "required" to f.required,
                "placeholder" to f.placeholder,
                "defaultValue" to f.defaultValue,
                "rows" to f.rows,
                "monospace" to f.monospace,
                "minLength" to f.minLength,
                "maxLength" to f.maxLength
            )
            is WorkspaceActionField.Number -> mapOf(
                "type" to "number",
                "id" to f.id,
                "label" to f.label,
                "required" to f.required,
                "defaultValue" to f.defaultValue,
                "min" to (if (f.min.isFinite()) f.min else null),
                "max" to (if (f.max.isFinite()) f.max else null),
                "step" to f.step,
                "integerOnly" to f.integerOnly
            )
            is WorkspaceActionField.Select -> mapOf(
                "type" to "select",
                "id" to f.id,
                "label" to f.label,
                "required" to f.required,
                "options" to f.resolvedOptions().map { mapOf("value" to it.value, "label" to it.label) },
                "defaultValue" to f.defaultValue
            )
            is WorkspaceActionField.Checkbox -> mapOf(
                "type" to "checkbox",
                "id" to f.id,
                "label" to f.label,
                "required" to f.required,
                "defaultValue" to f.defaultValue
            )
            is WorkspaceActionField.FileUpload -> mapOf(
                "type" to "file",
                "id" to f.id,
                "label" to f.label,
                "required" to f.required,
                "acceptExtensions" to f.acceptExtensions
            )
        }
    }
