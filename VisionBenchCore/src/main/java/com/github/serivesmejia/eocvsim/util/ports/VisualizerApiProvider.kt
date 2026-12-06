/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.util.ports

import org.deltacv.eocvsim.plugin.EOCVSimPlugin
import org.deltacv.eocvsim.plugin.api.VisualizerApi

fun interface VisualizerApiProvider {
    fun create(owner: EOCVSimPlugin): VisualizerApi
}
