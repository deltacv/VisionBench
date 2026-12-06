/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.util

import java.io.File

/**
 * UI-agnostic file filter metadata (description + allowed extensions without leading dots).
 */
data class InputFileFilter(
    val description: String,
    val extensions: List<String>
) {
    fun accept(file: File): Boolean =
        file.isFile && extensions.any { file.extension.equals(it, ignoreCase = true) }
}

object InputFileFilters {
    @JvmField
    val imagesFilter = InputFileFilter(
        "Images",
        listOf("jpg", "jpeg", "jpe", "jp2", "bmp", "png", "tiff", "tif")
    )

    @JvmField
    val videoMediaFilter = InputFileFilter(
        "Video Media",
        listOf("avi", "mkv", "mov", "mp4")
    )

    @JvmField
    val recordedVideoFilter = InputFileFilter(
        "AVI (*.avi)",
        listOf("avi")
    )

    @JvmField
    val logFileFilter = InputFileFilter(
        "Log File (*.log)",
        listOf("log")
    )
}
