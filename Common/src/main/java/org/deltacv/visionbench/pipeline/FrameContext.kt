/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.visionbench.pipeline

import org.deltacv.eocvsim.stream.ImageStreamer
import org.opencv.core.Mat
import java.util.function.Consumer

/**
 * Per-frame execution context passed to [VisionBenchPipeline.process].
 */
class FrameContext(
    val captureTimeNanos: Long,
    private val streamer: ImageStreamer? = null
) {
    var overlayActions: MutableList<Consumer<DrawContext>>? = null
        private set

    var exportedValues: MutableMap<String, ExportedValue>? = null
        private set

    sealed interface ExportedValue {
        data class BooleanVal(val value: Boolean) : ExportedValue
        data class IntVal(val value: Long) : ExportedValue
        data class DoubleVal(val value: Double) : ExportedValue
        data class StringVal(val value: String) : ExportedValue
        data class BooleanArrayVal(val value: BooleanArray) : ExportedValue
        data class IntArrayVal(val value: LongArray) : ExportedValue
        data class DoubleArrayVal(val value: DoubleArray) : ExportedValue
        data class StringArrayVal(val value: Array<String>) : ExportedValue
        data class RawVal(val value: ByteArray) : ExportedValue
    }

    private fun putExport(key: String, value: ExportedValue) {
        val map = exportedValues ?: LinkedHashMap<String, ExportedValue>(4).also { exportedValues = it }
        map[key] = value
    }

    fun exportBoolean(key: String, value: Boolean) = putExport(key, ExportedValue.BooleanVal(value))

    fun exportInt(key: String, value: Long) = putExport(key, ExportedValue.IntVal(value))

    fun exportInt(key: String, value: Int) = putExport(key, ExportedValue.IntVal(value.toLong()))

    fun exportDouble(key: String, value: Double) = putExport(key, ExportedValue.DoubleVal(value))

    fun exportFloat(key: String, value: Float) = putExport(key, ExportedValue.DoubleVal(value.toDouble()))

    fun exportString(key: String, value: String) = putExport(key, ExportedValue.StringVal(value))

    fun exportBooleanArray(key: String, value: BooleanArray) = putExport(key, ExportedValue.BooleanArrayVal(value))

    fun exportIntArray(key: String, value: LongArray) = putExport(key, ExportedValue.IntArrayVal(value))

    fun exportIntArray(key: String, value: IntArray) =
        putExport(key, ExportedValue.IntArrayVal(LongArray(value.size) { value[it].toLong() }))

    fun exportDoubleArray(key: String, value: DoubleArray) = putExport(key, ExportedValue.DoubleArrayVal(value))

    fun exportStringArray(key: String, value: Array<String>) = putExport(key, ExportedValue.StringArrayVal(value))

    fun exportRaw(key: String, value: ByteArray) = putExport(key, ExportedValue.RawVal(value))

    /**
     * Registers an overlay draw callback for this frame. Multiple calls per frame are executed in order.
     */
    fun overlay(block: Consumer<DrawContext>) {
        val list = overlayActions ?: ArrayList<Consumer<DrawContext>>(2).also { overlayActions = it }
        list.add(block)
    }

    /**
     * Streams an intermediate debug [Mat] to the configured [ImageStreamer], if available.
     */
    @JvmOverloads
    fun stream(id: Int, image: Mat, cvtCode: Int? = null) {
        streamer?.sendFrame(id, image, cvtCode)
    }
}
