/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.util.io

import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.util.event.ParamEventHandler
import org.deltacv.common.util.loggerOf
import org.slf4j.Logger
import java.io.File
import java.nio.file.*
import java.nio.file.StandardWatchEventKinds.*
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Class to watch for changes in files in a directory with exclusion filtering and debouncing.
 * @param watchingDirectories the directories to watch
 * @param watchingFileExtensions the file extensions to watch, if null, all files will be watched
 * @param name the name of the file watcher (for logging purposes)
 * @param excludedDirectories directories (and their subtrees) excluded from watching
 * @param ignoredFileNames exact file names ignored from change notifications
 * @param debounceMs debounce window in milliseconds to coalesce burst file changes
 */
class FileWatcher @JvmOverloads constructor(
    watchingDirectories: List<File>,
    watchingFileExtensions: List<String>?,
    name: String,
    excludedDirectories: List<Path> = emptyList(),
    ignoredFileNames: Set<String> = emptySet(),
    private val debounceMs: Long = 200L
) {

    private val TAG = "FileWatcher-$name"

    /**
     * Event handler for when a debounced change batch is detected
     */
    val onChange = EventHandler("OnChange-$TAG")

    /**
     * Parameterized event handler delivering the batch of changed [Path]s
     */
    val onPathsChange = ParamEventHandler<Set<Path>>("OnPathsChange-$TAG")

    @Volatile
    var lastModifiedPaths: Set<Path> = emptySet()
        private set

    val logger by loggerOf(TAG)

    private val executor: ExecutorService = Executors.newSingleThreadExecutor {
        Thread(it, TAG).apply { isDaemon = true }
    }

    private val debounceScheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor {
        Thread(it, "$TAG-Debounce").apply { isDaemon = true }
    }

    private val runner = Runner(
        watchingDirectories,
        watchingFileExtensions,
        excludedDirectories,
        ignoredFileNames,
        debounceMs,
        debounceScheduler,
        { batch ->
            lastModifiedPaths = batch
            onPathsChange.run(batch)
            onChange.run()
        },
        logger
    )

    /**
     * Start the file watcher (async)
     */
    fun init() {
        executor.execute(runner)
    }

    /**
     * Wait until initial directory registration has completed.
     */
    fun awaitReady(timeoutMs: Long = 5000L): Boolean = runner.awaitReady(timeoutMs)

    /**
     * Stop the file watcher
     */
    fun stop() {
        runner.stop()
        executor.shutdownNow()
        debounceScheduler.shutdownNow()
    }

    // ======================================================================

    private class Runner(
        watchingDirectories: List<File>,
        watchingFileExtensions: List<String>?,
        excludedDirectories: List<Path>,
        ignoredFileNames: Set<String>,
        private val debounceMs: Long,
        private val debounceScheduler: ScheduledExecutorService,
        private val dispatchBatch: (Set<Path>) -> Unit,
        val logger: Logger
    ) : Runnable {

        private companion object {
            val IS_WINDOWS = System.getProperty("os.name", "")
                .lowercase(Locale.ROOT)
                .contains("win")
        }

        private val running = AtomicBoolean(true)
        private val readyLatch = CountDownLatch(1)
        private val watchService = FileSystems.getDefault().newWatchService()

        private val extensionSet = watchingFileExtensions
            ?.map { it.lowercase(Locale.ROOT) }
            ?.toSet()

        private val roots = watchingDirectories
            .map { it.toPath().toAbsolutePath().normalize() }
            .distinct()

        private val excludedNormalized = excludedDirectories
            .map { it.toAbsolutePath().normalize() }
            .distinct()

        private val ignoredNames = ignoredFileNames
            .map { if (IS_WINDOWS) it.lowercase(Locale.ROOT) else it }
            .toSet()

        private val batchLock = Any()
        private val pendingPaths = LinkedHashSet<Path>()
        private var scheduledFlush: ScheduledFuture<*>? = null

        fun awaitReady(timeoutMs: Long): Boolean = readyLatch.await(timeoutMs, TimeUnit.MILLISECONDS)

        override fun run() {
            val dirList = roots.joinToString("\n") { it.toString() }
            logger.info("Starting to watch directories in:\n$dirList")

            try {
                try {
                    roots.forEach { registerRecursively(it) }
                } finally {
                    readyLatch.countDown()
                }

                while (running.get()) {
                    val key = try {
                        watchService.take()
                    } catch (_: ClosedWatchServiceException) {
                        break
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }

                    val dir = key.watchable() as Path

                    for (event in key.pollEvents()) {
                        val kind = event.kind()
                        if (kind == OVERFLOW) continue

                        val relative = event.context() as Path
                        val fullPath = dir.resolve(relative).toAbsolutePath().normalize()

                        if (isExcluded(fullPath)) continue

                        // Register new subdirectories on the fly
                        if (kind == ENTRY_CREATE && Files.isDirectory(fullPath)) {
                            registerRecursively(fullPath)
                        }

                        if (isIgnoredFile(fullPath)) continue
                        if (!matchesExtension(fullPath)) continue

                        logger.info("Change detected in $fullPath")
                        enqueuePath(fullPath)
                    }

                    if (!key.reset()) {
                        logger.warn("WatchKey no longer valid for $dir")
                    }
                }
            } finally {
                synchronized(batchLock) {
                    scheduledFlush?.cancel(false)
                    scheduledFlush = null
                    pendingPaths.clear()
                }
                try {
                    watchService.close()
                } catch (_: Exception) {
                }

                logger.info("Stopped watching directories:\n$dirList")
            }
        }

        fun stop() {
            running.set(false)
            synchronized(batchLock) {
                scheduledFlush?.cancel(false)
                scheduledFlush = null
                pendingPaths.clear()
            }
            try {
                watchService.close()
            } catch (_: Exception) {
            }
        }

        private fun enqueuePath(path: Path) {
            if (debounceMs <= 0L) {
                dispatchBatch(setOf(path))
                return
            }

            synchronized(batchLock) {
                if (!running.get()) return
                pendingPaths.add(path)
                scheduledFlush?.cancel(false)
                scheduledFlush = try {
                    debounceScheduler.schedule({
                        val batch = synchronized(batchLock) {
                            if (!running.get() || pendingPaths.isEmpty()) return@schedule
                            val copy = pendingPaths.toSet()
                            pendingPaths.clear()
                            copy
                        }
                        dispatchBatch(batch)
                    }, debounceMs, TimeUnit.MILLISECONDS)
                } catch (_: Exception) {
                    null
                }
            }
        }

        private fun registerRecursively(root: Path) {
            if (!Files.isDirectory(root) || isExcluded(root)) return

            try {
                Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
                    override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                        val normalized = dir.toAbsolutePath().normalize()
                        if (isExcluded(normalized)) {
                            return FileVisitResult.SKIP_SUBTREE
                        }
                        try {
                            normalized.register(
                                watchService,
                                ENTRY_CREATE,
                                ENTRY_MODIFY,
                                ENTRY_DELETE
                            )
                        } catch (e: Exception) {
                            logger.warn("Failed to register directory: $normalized", e)
                        }
                        return FileVisitResult.CONTINUE
                    }
                })
            } catch (e: Exception) {
                logger.warn("Failed to walk directory for watching: $root", e)
            }
        }

        private fun isExcluded(path: Path): Boolean {
            val normalized = path.toAbsolutePath().normalize()
            return excludedNormalized.any { ex ->
                if (IS_WINDOWS) {
                    normalized.startsWith(ex) || normalized.toString().equals(ex.toString(), ignoreCase = true) ||
                        normalized.toString().lowercase(Locale.ROOT).startsWith(ex.toString().lowercase(Locale.ROOT) + File.separator)
                } else {
                    normalized.startsWith(ex)
                }
            }
        }

        private fun isIgnoredFile(path: Path): Boolean {
            if (ignoredNames.isEmpty()) return false
            val rawName = path.fileName?.toString() ?: return false
            val key = if (IS_WINDOWS) rawName.lowercase(Locale.ROOT) else rawName
            return key in ignoredNames
        }

        private fun matchesExtension(path: Path): Boolean {
            val set = extensionSet ?: return true
            val name = path.fileName?.toString() ?: return false
            val dot = name.lastIndexOf('.')
            if (dot == -1) return false
            return name.substring(dot + 1).lowercase(Locale.ROOT) in set
        }
    }
}
