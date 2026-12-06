/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.config

import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

enum class PickerColorSpace(val cvtCode: Int) {
    YCrCb(Imgproc.COLOR_RGB2YCrCb),
    HSV(Imgproc.COLOR_RGB2HSV),
    RGB(Imgproc.COLOR_RGBA2RGB),
    Lab(Imgproc.COLOR_RGB2Lab)
}

enum class ConfigSource(val description: String) {
    LOCAL("From local config"),
    GLOBAL("From global config"),
    GLOBAL_DEFAULT("From default global config"),
    TYPE_SPECIFIC("From type config")
}

enum class FieldPanelMode {
    TEXTBOXES,
    SLIDERS
}

data class TunableFieldConfig(
    var sliderRange: Size,
    var pickerColorSpace: PickerColorSpace,
    var fieldPanelMode: FieldPanelMode,
    var source: ConfigSource
)
