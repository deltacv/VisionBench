/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.eocvsim.plugin.api

/**
 * Standardized, UI-agnostic icon identifiers for plugin descriptors
 * (such as [PipelineManagerApi.PipelineActionDescriptor], [WorkspaceActionDescriptor], etc.).
 *
 * Mapped to native icons in Desktop/Swing and SVG icons in the Web UI.
 */
enum class ApiIcon(val id: String) {
    EDIT("edit"),
    GRAPH("graph"),
    CODE("code"),
    PLAY("play"),
    STOP("stop"),
    PAUSE("pause"),
    REFRESH("refresh"),
    SETTINGS("settings"),
    WRENCH("wrench"),
    TRASH("trash"),
    PLUS("plus"),
    MINUS("minus"),
    SEARCH("search"),
    FOLDER("folder"),
    FILE("file"),
    OPEN_EXTERNAL("open-external"),
    DOWNLOAD("download"),
    UPLOAD("upload"),
    EYE("eye"),
    LOCK("lock"),
    UNLOCK("unlock"),
    INFO("info"),
    WARNING("warning"),
    CHECK("check"),
    CLOSE("close"),
    SPARKLES("sparkles");

    companion object {
        fun fromId(id: String?): ApiIcon? =
            id?.trim()?.lowercase()?.let { normalized -> entries.firstOrNull { it.id == normalized } }
    }
}
