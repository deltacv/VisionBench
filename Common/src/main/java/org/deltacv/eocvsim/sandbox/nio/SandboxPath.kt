/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.eocvsim.sandbox.nio

import java.io.File
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.ProviderMismatchException
import java.nio.file.WatchEvent
import java.nio.file.WatchKey
import java.nio.file.WatchService

/**
 * Virtualized [Path] confined to a [SandboxFileSystem].
 *
 * Normalized separators use `/` and string representations never expose
 * underlying host filesystem paths.
 */
class SandboxPath internal constructor(
    private val fs: SandboxFileSystem,
    private val absolute: Boolean,
    internal val segments: List<String>
) : Path {

    internal companion object {
        private val DRIVE_PREFIX_REGEX = Regex("^[A-Za-z]:.*")

        fun root(fs: SandboxFileSystem): SandboxPath = SandboxPath(fs, true, emptyList())

        fun parse(fs: SandboxFileSystem, first: String, vararg more: String?): SandboxPath {
            val rawParts = mutableListOf(first)
            for (part in more) {
                if (part != null) rawParts.add(part)
            }

            for (raw in rawParts) {
                if (raw.indexOf('\u0000') != -1) {
                    throw InvalidPathException(raw, "Null byte is not permitted in sandbox path")
                }
                if (raw.startsWith("\\\\") || raw.startsWith("//")) {
                    throw SecurityException("Host UNC paths are not permitted in sandbox")
                }
                if (DRIVE_PREFIX_REGEX.matches(raw)) {
                    throw SecurityException("Host drive paths are not permitted in sandbox")
                }
            }

            val normalizedFirst = first.replace('\\', '/')
            val isAbs = normalizedFirst.startsWith("/")

            val stack = mutableListOf<String>()
            for (raw in rawParts) {
                val clean = raw.replace('\\', '/')
                if (DRIVE_PREFIX_REGEX.matches(clean)) {
                    throw SecurityException("Host drive paths are not permitted in sandbox")
                }
                for (token in clean.split('/')) {
                    when (token) {
                        "", "." -> Unit
                        ".." -> {
                            if (stack.isEmpty()) {
                                throw SecurityException("Path escapes sandbox root")
                            }
                            stack.removeAt(stack.lastIndex)
                        }
                        else -> stack.add(token)
                    }
                }
            }

            return SandboxPath(fs, isAbs, stack.toList())
        }
    }

    override fun getFileSystem(): SandboxFileSystem = fs

    override fun isAbsolute(): Boolean = absolute

    override fun getRoot(): Path? = if (absolute) root(fs) else null

    override fun getFileName(): Path? =
        if (segments.isEmpty()) null else SandboxPath(fs, false, listOf(segments.last()))

    override fun getParent(): Path? {
        if (segments.isEmpty()) return null
        if (segments.size == 1) return if (absolute) root(fs) else null
        return SandboxPath(fs, absolute, segments.dropLast(1))
    }

    override fun getNameCount(): Int = segments.size

    override fun getName(index: Int): Path {
        if (index < 0 || index >= segments.size) {
            throw IllegalArgumentException("Invalid segment index $index for path $this")
        }
        return SandboxPath(fs, false, listOf(segments[index]))
    }

    override fun subpath(beginIndex: Int, endIndex: Int): Path {
        if (beginIndex < 0 || endIndex > segments.size || beginIndex >= endIndex) {
            throw IllegalArgumentException("Invalid subpath range [$beginIndex, $endIndex) for path $this")
        }
        return SandboxPath(fs, false, segments.subList(beginIndex, endIndex).toList())
    }

    override fun startsWith(other: Path): Boolean {
        if (other !is SandboxPath || other.fs !== fs) return false
        if (absolute != other.absolute) return false
        if (other.segments.size > segments.size) return false
        return segments.subList(0, other.segments.size) == other.segments
    }

    override fun endsWith(other: Path): Boolean {
        if (other !is SandboxPath || other.fs !== fs) return false
        if (other.segments.size > segments.size) return false
        if (other.absolute && (!absolute || other.segments.size != segments.size)) return false
        return segments.subList(segments.size - other.segments.size, segments.size) == other.segments
    }

    override fun normalize(): Path = this

    override fun resolve(other: Path): Path {
        val otherSandbox = ensureSameFs(other)
        if (otherSandbox.absolute) return otherSandbox
        if (otherSandbox.segments.isEmpty()) return this

        val combined = segments.toMutableList()
        for (seg in otherSandbox.segments) {
            when (seg) {
                "", "." -> Unit
                ".." -> {
                    if (combined.isEmpty()) {
                        throw SecurityException("Path escapes sandbox root")
                    }
                    combined.removeAt(combined.lastIndex)
                }
                else -> combined.add(seg)
            }
        }
        return SandboxPath(fs, absolute, combined.toList())
    }

    override fun resolve(other: String): Path = resolve(parse(fs, other))

    override fun relativize(other: Path): Path {
        val otherSandbox = ensureSameFs(other)
        if (absolute != otherSandbox.absolute) {
            throw IllegalArgumentException("Cannot relativize paths of different absoluteness: $this vs $otherSandbox")
        }
        var common = 0
        val minSize = minOf(segments.size, otherSandbox.segments.size)
        while (common < minSize && segments[common] == otherSandbox.segments[common]) {
            common++
        }
        if (common < segments.size) {
            throw SecurityException("Relativizing upward past parent would escape sandbox containment")
        }
        return SandboxPath(fs, false, otherSandbox.segments.subList(common, otherSandbox.segments.size).toList())
    }

    override fun toUri(): java.net.URI {
        throw UnsupportedOperationException("SandboxPath does not expose host URIs")
    }

    override fun toAbsolutePath(): Path =
        if (absolute) this else SandboxPath(fs, true, segments)

    override fun toRealPath(vararg options: LinkOption): Path {
        fs.verifyContainment(this)
        return toAbsolutePath()
    }

    override fun toFile(): File {
        throw UnsupportedOperationException("SandboxPath cannot be converted to java.io.File")
    }

    override fun register(
        watcher: WatchService,
        events: Array<out WatchEvent.Kind<*>>,
        vararg modifiers: WatchEvent.Modifier
    ): WatchKey {
        throw UnsupportedOperationException("WatchService registration is not supported on SandboxPath")
    }

    override fun compareTo(other: Path): Int {
        val otherSandbox = ensureSameFs(other)
        return toString().compareTo(otherSandbox.toString())
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SandboxPath) return false
        return fs === other.fs && absolute == other.absolute && segments == other.segments
    }

    override fun hashCode(): Int {
        var result = System.identityHashCode(fs)
        result = 31 * result + absolute.hashCode()
        result = 31 * result + segments.hashCode()
        return result
    }

    override fun toString(): String {
        val joined = segments.joinToString("/")
        return if (absolute) "/$joined" else joined
    }

    internal fun relativeKey(): String = segments.joinToString("/")

    private fun ensureSameFs(other: Path): SandboxPath {
        if (other !is SandboxPath || other.fs !== fs) {
            throw ProviderMismatchException("Path belongs to a different filesystem")
        }
        return other
    }
}
