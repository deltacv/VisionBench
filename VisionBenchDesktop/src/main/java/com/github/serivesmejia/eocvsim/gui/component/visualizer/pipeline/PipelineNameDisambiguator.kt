/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.gui.component.visualizer.pipeline

internal object PipelineNameDisambiguator {

    private const val MAX_CONTEXT_LEN = 22

    data class Entry(
        val key: Int,
        val name: String,
        val fullName: String
    )

    /**
     * Computes a compact disambiguating path prefix (ending with `/`) for each entry
     * whose [Entry.name] collides with at least one other entry.
     * Unique names map to `""`.
     */
    fun computePrefixes(entries: List<Entry>): Map<Int, String> {
        val result = HashMap<Int, String>(entries.size)
        val byName = entries.groupBy { it.name }

        for ((_, group) in byName) {
            if (group.size <= 1) {
                for (entry in group) {
                    result[entry.key] = ""
                }
                continue
            }

            val segmentsByKey = group.associate { it.key to extractPackageSegments(it.fullName, it.name) }

            for (entry in group) {
                val segs = segmentsByKey[entry.key].orEmpty()
                if (segs.isEmpty()) {
                    val anyNonEmpty = group.any { it.key != entry.key && segmentsByKey[it.key].orEmpty().isNotEmpty() }
                    result[entry.key] = if (anyNonEmpty) "(default)/" else ""
                    continue
                }

                var chosenK = segs.size
                for (k in 1..segs.size) {
                    val mySuffix = segs.takeLast(k)
                    val collides = group.any { other ->
                        if (other.key == entry.key) return@any false
                        val otherSegs = segmentsByKey[other.key].orEmpty()
                        otherSegs.size >= k && otherSegs.takeLast(k) == mySuffix
                    }
                    if (!collides) {
                        chosenK = k
                        break
                    }
                }

                val suffix = segs.takeLast(chosenK)
                val hasMorePrefix = chosenK < segs.size
                result[entry.key] = formatCompactPrefix(suffix, hasMorePrefix)
            }
        }

        return result
    }

    private fun extractPackageSegments(fullName: String, simpleName: String): List<String> {
        val parts = fullName.split('.', '/').filter { it.isNotBlank() }
        return if (parts.isNotEmpty() && parts.last() == simpleName) {
            parts.dropLast(1)
        } else if (parts.size > 1) {
            parts.dropLast(1)
        } else {
            emptyList()
        }
    }

    private fun formatCompactPrefix(suffix: List<String>, hasMorePrefix: Boolean): String {
        val lead = if (hasMorePrefix) "../" else ""
        val full = "$lead${suffix.joinToString("/")}/"
        if (full.length <= MAX_CONTEXT_LEN) return full

        val head = suffix.first().let { if (it.length > 10) "${it.take(9)}.." else it }
        val tail = suffix.drop(1).map { seg ->
            if (seg.length > 3) "${seg.take(1)}.." else seg
        }

        val compacted = if (tail.size > 2) {
            listOf(head, "..", tail.last())
        } else {
            listOf(head) + tail
        }

        return "$lead${compacted.joinToString("/")}/"
    }
}
