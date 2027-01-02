/*
 * Copyright (c) 2024 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.eocvsim.sandbox.nio

import org.deltacv.common.util.loggerForThis
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.SeekableByteChannel
import java.nio.charset.Charset
import java.nio.file.*
import java.nio.file.attribute.FileAttribute
import java.nio.file.attribute.UserPrincipalLookupService
import java.nio.file.spi.FileSystemProvider
import java.util.Locale
import java.util.stream.Collectors
import java.util.stream.Stream
import kotlin.io.path.exists

/**
 * Sandboxed NIO [FileSystem] supporting both plugin-private ZIP filesystems
 * and chroot-confined host directories.
 *
 * Host filesystem references remain private and all returned [Path] instances are
 * virtualized [SandboxPath]s confined within the sandbox root.
 */
class SandboxFileSystem private constructor(
    private val backingFs: FileSystem,
    private val realRoot: Path,
    val hash: String,
    private val ownsBackingFs: Boolean,
    private val readOnlyNormalizedPaths: Set<String>,
    private val onMutate: ((Path) -> Unit)?
) : FileSystem() {

    /**
     * Opens a plugin-private sandbox backed by a ZIP/filesystem archive at [path].
     */
    constructor(path: Path, hash: String) : this(
        backingFs = FileSystems.newFileSystem(path),
        realRoot = nullRootMarker(path),
        hash = hash,
        ownsBackingFs = true,
        readOnlyNormalizedPaths = emptySet(),
        onMutate = null
    )

    companion object {
        private val IS_WINDOWS = System.getProperty("os.name", "")
            .lowercase(Locale.ROOT)
            .contains("win")

        private fun nullRootMarker(zipPath: Path): Path {
            // Defer realRoot resolution via initializer below; this marker is replaced immediately.
            return zipPath
        }

        private fun normalizeReadOnlySet(paths: Set<String>): Set<String> {
            return paths.mapNotNull { raw ->
                val clean = raw.replace('\\', '/').trim().trim('/')
                if (clean.isEmpty()) null else if (IS_WINDOWS) clean.lowercase(Locale.ROOT) else clean
            }.toSet()
        }

        /**
         * Creates a directory-confined sandbox rooted at [rootDirectory].
         */
        @JvmOverloads
        fun fromDirectory(
            rootDirectory: Path,
            scopeId: String,
            readOnlyPaths: Set<String> = emptySet(),
            onMutate: ((Path) -> Unit)? = null
        ): SandboxFileSystem {
            val normalizedRoot = rootDirectory.toAbsolutePath().normalize()
            if (!Files.exists(normalizedRoot)) {
                Files.createDirectories(normalizedRoot)
            }
            if (!Files.isDirectory(normalizedRoot)) {
                throw IllegalArgumentException("Sandbox root must be a directory")
            }
            val realRoot = normalizedRoot.toRealPath()
            return SandboxFileSystem(
                backingFs = realRoot.fileSystem,
                realRoot = realRoot,
                hash = scopeId,
                ownsBackingFs = false,
                readOnlyNormalizedPaths = normalizeReadOnlySet(readOnlyPaths),
                onMutate = onMutate
            )
        }
    }

    val logger by loggerForThis()

    private val sandboxRoot: Path = if (ownsBackingFs) {
        backingFs.getPath("/").toRealPath(LinkOption.NOFOLLOW_LINKS)
    } else {
        realRoot
    }

    @Volatile
    private var openFlag = true

    private var shutdownHook: Thread? = null

    init {
        logger.info("Loading filesystem $hash")

        if (ownsBackingFs) {
            val hook = Thread {
                if (isOpen) {
                    logger.info("SHUTDOWN - Unloading filesystem $hash")
                    close()
                }
            }
            shutdownHook = hook
            Runtime.getRuntime().addShutdownHook(hook)
        }
    }

    override fun close() {
        if (!openFlag) return
        openFlag = false
        shutdownHook?.let { hook ->
            if (Thread.currentThread() !== hook) {
                runCatching { Runtime.getRuntime().removeShutdownHook(hook) }
            }
            shutdownHook = null
        }
        if (ownsBackingFs) {
            backingFs.close()
        }
    }

    override fun provider(): FileSystemProvider {
        throw UnsupportedOperationException("SandboxFileSystem does not expose a host FileSystemProvider")
    }

    override fun isOpen(): Boolean = openFlag && (!ownsBackingFs || backingFs.isOpen)

    override fun isReadOnly(): Boolean = ownsBackingFs && backingFs.isReadOnly

    override fun getSeparator(): String = "/"

    override fun getRootDirectories(): Iterable<Path> = listOf(SandboxPath.root(this))

    override fun getFileStores(): Iterable<FileStore> {
        throw UnsupportedOperationException("SandboxFileSystem does not expose host FileStores")
    }

    override fun supportedFileAttributeViews(): Set<String> = setOf("basic")

    override fun getPath(first: String, vararg more: String?): SandboxPath {
        ensureOpen()
        return SandboxPath.parse(this, first, *more)
    }

    override fun getPathMatcher(syntaxAndPattern: String?): PathMatcher =
        backingFs.getPathMatcher(syntaxAndPattern)

    override fun getUserPrincipalLookupService(): UserPrincipalLookupService {
        throw UnsupportedOperationException("SandboxFileSystem does not expose UserPrincipalLookupService")
    }

    override fun newWatchService(): WatchService {
        throw UnsupportedOperationException("SandboxFileSystem does not expose a host WatchService")
    }

    internal fun verifyContainment(path: SandboxPath) {
        resolveAndCheck(path, writeAccess = false, allowRoot = true)
    }

    fun relativizeFromHost(hostPath: Path): SandboxPath? {
        if (!isOpen) return null
        val normalized = resolveHostPath(hostPath)
        if (!normalized.startsWith(sandboxRoot)) return null
        val rel = sandboxRoot.relativize(normalized)
        val segs = (0 until rel.nameCount)
            .map { rel.getName(it).toString() }
            .filter { it.isNotEmpty() && it != "." }
        return SandboxPath(this, true, segs)
    }

    private fun resolveHostPath(hostPath: Path): Path {
        val normalized = hostPath.toAbsolutePath().normalize()
        if (Files.exists(normalized)) {
            return runCatching { normalized.toRealPath() }.getOrElse { normalized }
        }
        // Resolve the deepest existing ancestor so Windows 8.3 short paths / symlinks still match sandboxRoot
        // even for deleted files.
        val missing = ArrayDeque<String>()
        var cursor: Path? = normalized
        while (cursor != null && !Files.exists(cursor)) {
            cursor.fileName?.toString()?.let { missing.addFirst(it) }
            cursor = cursor.parent
        }
        if (cursor == null) return normalized
        var resolved = runCatching { cursor.toRealPath() }.getOrElse { cursor }
        for (segment in missing) {
            resolved = resolved.resolve(segment)
        }
        return resolved.normalize()
    }

    private fun ensureOpen() {
        if (!isOpen) {
            throw ClosedFileSystemException()
        }
    }

    private fun isReadOnlyTarget(path: SandboxPath): Boolean {
        if (readOnlyNormalizedPaths.isEmpty()) return false
        val rel = path.relativeKey()
        val key = if (IS_WINDOWS) rel.lowercase(Locale.ROOT) else rel
        return key in readOnlyNormalizedPaths
    }

    private fun resolveAndCheck(
        path: Path,
        writeAccess: Boolean,
        allowRoot: Boolean = true
    ): Path {
        ensureOpen()
        if (path !is SandboxPath || path.fileSystem !== this) {
            throw ProviderMismatchException("Path is outside of this SandboxFileSystem")
        }

        if (!allowRoot && path.segments.isEmpty()) {
            throw SecurityException("Operation is not permitted on sandbox root")
        }

        if (writeAccess && isReadOnlyTarget(path)) {
            throw SecurityException("Path is read-only in sandbox: $path")
        }

        var candidate = sandboxRoot
        for (segment in path.segments) {
            candidate = candidate.resolve(segment)
        }
        candidate = candidate.normalize()

        if (!candidate.startsWith(sandboxRoot)) {
            throw SecurityException("Path escapes sandbox root: $path")
        }

        // Verify symlink/junction containment across existing ancestors and target.
        var probe: Path? = candidate
        while (probe != null && probe.startsWith(sandboxRoot)) {
            if (Files.isSymbolicLink(probe)) {
                val resolvedLink = try {
                    probe.toRealPath()
                } catch (e: IOException) {
                    throw SecurityException("Symbolic link target cannot escape or be dangling in sandbox: $path", e)
                }
                if (!resolvedLink.startsWith(sandboxRoot)) {
                    throw SecurityException("Symbolic link escapes sandbox root: $path")
                }
            }
            if (Files.exists(probe, LinkOption.NOFOLLOW_LINKS)) {
                val real = try {
                    probe.toRealPath()
                } catch (e: IOException) {
                    throw SecurityException("Unable to verify real path containment for $path", e)
                }
                if (!real.startsWith(sandboxRoot)) {
                    throw SecurityException("Path escapes sandbox root: $path")
                }
                break
            }
            if (probe == sandboxRoot) break
            probe = probe.parent
        }

        return candidate
    }

    private fun resolveHostPath(pathString: String, writeAccess: Boolean, allowRoot: Boolean = true): Pair<SandboxPath, Path> {
        val sp = getPath(pathString)
        return sp to resolveAndCheck(sp, writeAccess = writeAccess, allowRoot = allowRoot)
    }

    private fun notifyMutate(hostPath: Path) {
        onMutate?.invoke(hostPath.toAbsolutePath().normalize())
    }

    private fun wrapRealPath(realHostPath: Path): SandboxPath {
        val normalized = realHostPath.normalize()
        if (!normalized.startsWith(sandboxRoot)) {
            throw SecurityException("Result path escapes sandbox root")
        }
        val rel = sandboxRoot.relativize(normalized)
        val segs = (0 until rel.nameCount)
            .map { rel.getName(it).toString() }
            .filter { it.isNotEmpty() && it != "." }
        return SandboxPath(this, true, segs)
    }

    // =====================================================================
    // Core NIO Path operations
    // =====================================================================

    fun exists(path: Path, vararg options: LinkOption): Boolean {
        val real = resolveAndCheck(path, writeAccess = false)
        return Files.exists(real, *options)
    }

    fun exists(path: String, vararg options: LinkOption): Boolean =
        exists(getPath(path), *options)

    fun isDirectory(path: Path, vararg options: LinkOption): Boolean {
        val real = resolveAndCheck(path, writeAccess = false)
        return Files.isDirectory(real, *options)
    }

    fun isDirectory(path: String, vararg options: LinkOption): Boolean =
        isDirectory(getPath(path), *options)

    fun isRegularFile(path: Path, vararg options: LinkOption): Boolean {
        val real = resolveAndCheck(path, writeAccess = false)
        return Files.isRegularFile(real, *options)
    }

    fun isRegularFile(path: String, vararg options: LinkOption): Boolean =
        isRegularFile(getPath(path), *options)

    fun createFile(path: Path, vararg attrs: FileAttribute<*>): Path {
        val real = resolveAndCheck(path, writeAccess = true, allowRoot = false)
        Files.createFile(real, *attrs)
        notifyMutate(real)
        return path
    }

    fun createFile(path: String, vararg attrs: FileAttribute<*>): Path =
        createFile(getPath(path), *attrs)

    fun delete(path: Path) {
        val real = resolveAndCheck(path, writeAccess = true, allowRoot = false)
        Files.delete(real)
        notifyMutate(real)
    }

    fun delete(path: String) = delete(getPath(path))

    fun deleteIfExists(path: Path): Boolean {
        val real = resolveAndCheck(path, writeAccess = true, allowRoot = false)
        val deleted = Files.deleteIfExists(real)
        if (deleted) notifyMutate(real)
        return deleted
    }

    fun deleteIfExists(path: String): Boolean = deleteIfExists(getPath(path))

    fun deleteRecursively(path: Path): Boolean {
        val real = resolveAndCheck(path, writeAccess = true, allowRoot = false)
        if (!Files.exists(real, LinkOption.NOFOLLOW_LINKS)) return false
        if (Files.isDirectory(real, LinkOption.NOFOLLOW_LINKS)) {
            val entries = Files.walk(real).use { stream ->
                stream.sorted(Comparator.reverseOrder()).collect(Collectors.toList())
            }
            for (entry in entries) {
                if (isReadOnlyTarget(wrapRealPath(entry))) {
                    throw java.nio.file.AccessDeniedException(
                        path.toString(),
                        null,
                        "Cannot delete directory containing read-only path"
                    )
                }
            }
            for (entry in entries) {
                Files.deleteIfExists(entry)
                notifyMutate(entry)
            }
            return true
        }
        val deleted = Files.deleteIfExists(real)
        if (deleted) notifyMutate(real)
        return deleted
    }

    fun deleteRecursively(path: String): Boolean = deleteRecursively(getPath(path))

    fun copy(source: Path, target: Path, vararg options: CopyOption): Path {
        val realSource = resolveAndCheck(source, writeAccess = false, allowRoot = false)
        val realTarget = resolveAndCheck(target, writeAccess = true, allowRoot = false)
        Files.copy(realSource, realTarget, *options)
        notifyMutate(realTarget)
        return target
    }

    fun move(source: Path, target: Path, vararg options: CopyOption): Path {
        val realSource = resolveAndCheck(source, writeAccess = true, allowRoot = false)
        val realTarget = resolveAndCheck(target, writeAccess = true, allowRoot = false)
        Files.move(realSource, realTarget, *options)
        notifyMutate(realSource)
        notifyMutate(realTarget)
        return target
    }

    fun readAllBytes(path: Path): ByteArray {
        val real = resolveAndCheck(path, writeAccess = false, allowRoot = false)
        return Files.readAllBytes(real)
    }

    fun readAllBytes(path: String): ByteArray = readAllBytes(getPath(path))

    fun write(path: Path, bytes: ByteArray, vararg options: OpenOption): Path {
        val real = resolveAndCheck(path, writeAccess = true, allowRoot = false)
        Files.write(real, bytes, *options)
        notifyMutate(real)
        return path
    }

    fun write(path: String, bytes: ByteArray, vararg options: OpenOption): Path =
        write(getPath(path), bytes, *options)

    fun createDirectory(dir: Path, vararg attrs: FileAttribute<*>): Path {
        val real = resolveAndCheck(dir, writeAccess = true, allowRoot = false)
        Files.createDirectory(real, *attrs)
        notifyMutate(real)
        return dir
    }

    fun createDirectory(dir: String, vararg attrs: FileAttribute<*>): Path =
        createDirectory(getPath(dir), *attrs)

    fun createDirectories(dir: Path, vararg attrs: FileAttribute<*>): Path {
        val real = resolveAndCheck(dir, writeAccess = true, allowRoot = true)
        if (!real.exists()) {
            Files.createDirectories(real, *attrs)
            notifyMutate(real)
        }
        return dir
    }

    fun createDirectories(dir: String, vararg attrs: FileAttribute<*>): Path =
        createDirectories(getPath(dir), *attrs)

    fun list(dir: Path): Stream<Path> {
        val real = resolveAndCheck(dir, writeAccess = false)
        return Files.list(real).map { wrapRealPath(it) }
    }

    fun walk(start: Path, maxDepth: Int = Int.MAX_VALUE, vararg options: FileVisitOption): Stream<Path> {
        val real = resolveAndCheck(start, writeAccess = false)
        return Files.walk(real, maxDepth, *options).map { wrapRealPath(it) }
    }

    fun newInputStream(path: Path, vararg options: OpenOption): InputStream {
        val real = resolveAndCheck(path, writeAccess = false, allowRoot = false)
        return Files.newInputStream(real, *options)
    }

    fun newInputStream(path: String, vararg options: OpenOption): InputStream =
        newInputStream(getPath(path), *options)

    fun newOutputStream(path: Path, vararg options: OpenOption): OutputStream {
        val real = resolveAndCheck(path, writeAccess = true, allowRoot = false)
        val out = Files.newOutputStream(real, *options)
        notifyMutate(real)
        return object : FilterOutputStream(out) {
            override fun write(b: ByteArray, off: Int, len: Int) {
                out.write(b, off, len)
            }

            override fun close() {
                try {
                    super.close()
                } finally {
                    notifyMutate(real)
                }
            }
        }
    }

    fun newOutputStream(path: String, vararg options: OpenOption): OutputStream =
        newOutputStream(getPath(path), *options)

    fun newByteChannel(
        path: Path,
        options: Set<OpenOption>,
        vararg attrs: FileAttribute<*>
    ): SeekableByteChannel {
        val isWrite = options.any {
            it == StandardOpenOption.WRITE ||
                it == StandardOpenOption.APPEND ||
                it == StandardOpenOption.CREATE ||
                it == StandardOpenOption.CREATE_NEW ||
                it == StandardOpenOption.TRUNCATE_EXISTING ||
                it == StandardOpenOption.DELETE_ON_CLOSE
        }
        val real = resolveAndCheck(path, writeAccess = isWrite, allowRoot = false)
        val channel = Files.newByteChannel(real, options, *attrs)
        if (isWrite) notifyMutate(real)
        return channel
    }

    // =====================================================================
    // Ergonomic helpers
    // =====================================================================

    @JvmOverloads
    fun readText(path: Path, charset: Charset = Charsets.UTF_8): String =
        String(readAllBytes(path), charset)

    @JvmOverloads
    fun readText(path: String, charset: Charset = Charsets.UTF_8): String =
        readText(getPath(path), charset)

    @JvmOverloads
    fun writeText(
        path: Path,
        text: String,
        charset: Charset = Charsets.UTF_8,
        createParents: Boolean = true
    ): Path = writeBytes(path, text.toByteArray(charset), createParents)

    @JvmOverloads
    fun writeText(
        path: String,
        text: String,
        charset: Charset = Charsets.UTF_8,
        createParents: Boolean = true
    ): Path = writeText(getPath(path), text, charset, createParents)

    @JvmOverloads
    fun writeBytes(
        path: Path,
        bytes: ByteArray,
        createParents: Boolean = true
    ): Path {
        if (createParents) {
            path.parent?.let { createDirectories(it) }
        }
        return write(path, bytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)
    }

    @JvmOverloads
    fun writeBytes(
        path: String,
        bytes: ByteArray,
        createParents: Boolean = true
    ): Path = writeBytes(getPath(path), bytes, createParents)

    @JvmOverloads
    fun copyFromStream(
        input: InputStream,
        targetPath: Path,
        replaceExisting: Boolean = true,
        createParents: Boolean = true
    ): Path {
        val realTarget = resolveAndCheck(targetPath, writeAccess = true, allowRoot = false)
        if (createParents) {
            realTarget.parent?.let {
                if (!Files.exists(it)) Files.createDirectories(it)
            }
        }
        val options = if (replaceExisting) arrayOf(StandardCopyOption.REPLACE_EXISTING) else emptyArray()
        Files.copy(input, realTarget, *options)
        notifyMutate(realTarget)
        return targetPath
    }

    @JvmOverloads
    fun copyFromStream(
        input: InputStream,
        targetPath: String,
        replaceExisting: Boolean = true,
        createParents: Boolean = true
    ): Path = copyFromStream(input, getPath(targetPath), replaceExisting, createParents)

    @JvmOverloads
    fun listFiles(
        dirPath: String = "/",
        recursive: Boolean = false,
        extension: String? = null
    ): List<Path> = listFiles(getPath(dirPath), recursive, extension)

    @JvmOverloads
    fun listFiles(
        dirPath: Path,
        recursive: Boolean = false,
        extension: String? = null
    ): List<Path> {
        val realDir = resolveAndCheck(dirPath, writeAccess = false)
        if (!Files.isDirectory(realDir)) return emptyList()
        val extSuffix = extension?.trimStart('.')?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)

        val stream = if (recursive) Files.walk(realDir) else Files.list(realDir)
        return stream.use { s ->
            s.filter { Files.isRegularFile(it) }
                .filter { p ->
                    if (extSuffix == null) true
                    else p.fileName?.toString()?.lowercase(Locale.ROOT)?.endsWith(".$extSuffix") == true
                }
                .map { wrapRealPath(it) }
                .collect(Collectors.toList())
        }
    }
}
