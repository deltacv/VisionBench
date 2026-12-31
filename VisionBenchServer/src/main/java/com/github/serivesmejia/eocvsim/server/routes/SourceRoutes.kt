/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.server.routes

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.serivesmejia.eocvsim.input.InputSource
import com.github.serivesmejia.eocvsim.input.InputSourceManager
import com.github.serivesmejia.eocvsim.input.source.CameraSource
import com.github.serivesmejia.eocvsim.input.source.HttpSource
import com.github.serivesmejia.eocvsim.input.source.ImageSource
import com.github.serivesmejia.eocvsim.input.source.VideoSource
import com.github.serivesmejia.eocvsim.util.SysUtil
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.workspace.WorkspaceManager
import io.javalin.Javalin
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import org.opencv.core.Size
import org.wpilib.util.PixelFormat
import org.wpilib.vision.camera.UsbCamera
import org.wpilib.vision.camera.VideoMode
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

class SourceRoutes(
    private val mapper: ObjectMapper
) : ServerRoutes, KoinComponent {

    private val inputSourceManager: InputSourceManager by inject()
    private val workspaceManager: WorkspaceManager by inject()
    private val onMainLoop: EventHandler by inject(named("onMainLoop"))

    override fun register(javalin: Javalin) {
        javalin.get("/api/sources") { ctx ->
            ctx.json(buildSourcesPayload())
        }

        javalin.get("/api/cameras") { ctx ->
            val cameras = runCatching { UsbCamera.enumerateUsbCameras() }.getOrElse { emptyArray() }
            val payload = cameras.map { info ->
                val modes = runCatching {
                    val cam = UsbCamera(info.name, info.dev)
                    try {
                        cam.enumerateVideoModes()
                            .distinctBy { "${it.width}x${it.height}_${it.fps}_${it.pixelFormat}" }
                            .sortedWith(compareByDescending<VideoMode> { it.width * it.height }.thenByDescending { it.fps })
                            .map { m ->
                                mapOf(
                                    "width" to m.width,
                                    "height" to m.height,
                                    "fps" to m.fps,
                                    "pixelFormat" to m.pixelFormat.name
                                )
                            }
                    } finally {
                        cam.close()
                    }
                }.getOrElse { emptyList() }

                mapOf(
                    "dev" to info.dev,
                    "name" to info.name,
                    "path" to info.path,
                    "vendorId" to info.vendorId,
                    "productId" to info.productId,
                    "suggestedName" to inputSourceManager.tryName(info.name),
                    "modes" to modes
                )
            }
            ctx.json(mapOf("cameras" to payload))
        }

        javalin.post("/api/sources/upload") { ctx ->
            val uploaded = ctx.uploadedFile("file") ?: run {
                ctx.status(400).json(mapOf("error" to "Missing multipart 'file'"))
                return@post
            }

            val uploadDir = File(SysUtil.getEOCVSimFolder(), "uploaded_sources")
            uploadDir.mkdirs()

            val safeName = uploaded.filename().replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val target = File(uploadDir, "${System.currentTimeMillis()}_$safeName")
            uploaded.content().use { input ->
                Files.copy(input, target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }

            val baseName = safeName.substringBeforeLast('.', safeName)
            ctx.json(
                mapOf(
                    "ok" to true,
                    "path" to target.absolutePath,
                    "fileName" to target.name,
                    "suggestedName" to inputSourceManager.tryName(baseName)
                )
            )
        }

        javalin.post("/api/sources") { ctx ->
            val body = mapper.readTree(ctx.body())
            val type = body.get("type")?.asText()?.lowercase() ?: run {
                ctx.status(400).json(mapOf("error" to "Missing 'type' (image, video, camera, http)"))
                return@post
            }
            val select = body.get("select")?.asBoolean() ?: true
            val requestedName = body.get("name")?.asText()?.trim().orEmpty()

            val (finalName, source: InputSource) = when (type) {
                "image" -> {
                    val path = body.get("path")?.asText()?.trim().orEmpty()
                    val file = resolveAllowedMediaFile(path) ?: run {
                        ctx.status(400).json(mapOf("error" to "Image file does not exist or is outside allowed directories"))
                        return@post
                    }
                    val w = body.get("width")?.asDouble() ?: 0.0
                    val h = body.get("height")?.asDouble() ?: 0.0
                    val name = inputSourceManager.tryName(requestedName.ifEmpty { file.nameWithoutExtension })
                    name to ImageSource(file.absolutePath, Size(w, h))
                }
                "video" -> {
                    val path = body.get("path")?.asText()?.trim().orEmpty()
                    val file = resolveAllowedMediaFile(path) ?: run {
                        ctx.status(400).json(mapOf("error" to "Video file does not exist or is outside allowed directories"))
                        return@post
                    }
                    val w = body.get("width")?.asDouble() ?: 0.0
                    val h = body.get("height")?.asDouble() ?: 0.0
                    val name = inputSourceManager.tryName(requestedName.ifEmpty { file.nameWithoutExtension })
                    name to VideoSource(file.absolutePath, Size(w, h))
                }
                "http" -> {
                    val url = body.get("url")?.asText()?.trim().orEmpty()
                    val parsedUri = runCatching { java.net.URI.create(url) }.getOrNull()
                    val scheme = parsedUri?.scheme?.lowercase()
                    if (url.isEmpty() || parsedUri == null || (scheme != "http" && scheme != "https") || parsedUri.host.isNullOrBlank()) {
                        ctx.status(400).json(mapOf("error" to "Invalid or missing http/https 'url'"))
                        return@post
                    }
                    val name = inputSourceManager.tryName(requestedName.ifEmpty { "HttpCamera" })
                    name to HttpSource(url)
                }
                "camera" -> {
                    val dev = body.get("dev")?.asInt() ?: -1
                    val cameras = runCatching { UsbCamera.enumerateUsbCameras() }.getOrElse { emptyArray() }
                    val info = cameras.find { it.dev == dev } ?: run {
                        ctx.status(404).json(mapOf("error" to "Camera dev=$dev not found"))
                        return@post
                    }
                    val exactPortMatch = body.get("exactPortMatch")?.asBoolean() ?: false
                    val w = body.get("width")?.asInt() ?: 640
                    val h = body.get("height")?.asInt() ?: 480
                    val fps = body.get("fps")?.asInt() ?: 30
                    val pfStr = body.get("pixelFormat")?.asText() ?: "MJPEG"
                    val pf = runCatching { PixelFormat.valueOf(pfStr) }.getOrElse { PixelFormat.MJPEG }
                    val mode = VideoMode(pf, w, h, fps)
                    val name = inputSourceManager.tryName(requestedName.ifEmpty { info.name })
                    name to CameraSource(info.name, info.dev, exactPortMatch, info.vendorId, info.productId, mode)
                }
                else -> {
                    ctx.status(400).json(mapOf("error" to "Unsupported source type '$type'"))
                    return@post
                }
            }

            onMainLoop.once {
                inputSourceManager.addInputSource(finalName, source, dispatchedByUser = true)
                if (select) {
                    inputSourceManager.setInputSource(finalName, false)
                }
            }

            ctx.json(mapOf("ok" to true, "name" to finalName))
        }

        javalin.post("/api/sources/select") { ctx ->
            val name = mapper.readTree(ctx.body()).get("name")?.asText()
            if (name.isNullOrBlank() || !inputSourceManager.sources.containsKey(name)) {
                ctx.status(404).json(mapOf("error" to "Input source not found"))
                return@post
            }

            onMainLoop.once {
                inputSourceManager.setInputSource(name)
            }
            ctx.json(mapOf("ok" to true, "selected" to name))
        }

        javalin.delete("/api/sources/{name}") { ctx ->
            val name = ctx.pathParam("name")
            val src = inputSourceManager.sources[name]
            if (src == null) {
                ctx.status(404).json(mapOf("error" to "Input source not found"))
                return@delete
            }
            if (src.isDefault) {
                ctx.status(400).json(mapOf("error" to "Cannot delete default input source"))
                return@delete
            }

            onMainLoop.once {
                if (inputSourceManager.currentInputSource?.name == name) {
                    val fallback = inputSourceManager.sources.values.firstOrNull { it.isDefault }?.name
                    inputSourceManager.setInputSource(fallback)
                }
                inputSourceManager.deleteInputSource(name)
            }
            ctx.json(mapOf("ok" to true, "deleted" to name))
        }
    }

    private fun resolveAllowedMediaFile(rawPath: String): File? {
        if (rawPath.isEmpty()) return null
        val candidate = runCatching { File(rawPath).canonicalFile }.getOrNull() ?: return null
        if (!candidate.exists() || !candidate.isFile) return null
        val uploadsRoot = File(SysUtil.getEOCVSimFolder(), "uploaded_sources").canonicalFile.toPath()
        val workspaceRoot = workspaceManager.workspaceFile.canonicalFile.toPath()
        val candidatePath = candidate.toPath()
        return if (candidatePath.startsWith(uploadsRoot) || candidatePath.startsWith(workspaceRoot)) candidate else null
    }

    fun buildSourcesPayload(): Map<String, Any?> = mapOf(
        "active" to inputSourceManager.currentInputSource?.name,
        "sources" to inputSourceManager.sources.keys.toList(),
        "items" to inputSourceManager.sources.values.map { src ->
            mapOf(
                "name" to src.name,
                "type" to src.javaClass.simpleName,
                "isDefault" to src.isDefault
            )
        }
    )
}
