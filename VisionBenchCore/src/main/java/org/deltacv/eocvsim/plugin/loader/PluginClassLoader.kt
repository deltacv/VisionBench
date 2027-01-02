/*
 * Copyright (c) 2024 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.eocvsim.plugin.loader

import com.github.serivesmejia.eocvsim.util.SysUtil
import com.github.serivesmejia.eocvsim.util.extension.removeFromEnd
import org.deltacv.eocvsim.sandbox.restrictions.MethodCallByteCodeChecker
import org.deltacv.eocvsim.sandbox.restrictions.dynamicCodeExactMatchBlacklist
import org.deltacv.eocvsim.sandbox.restrictions.dynamicCodeMethodBlacklist
import org.deltacv.eocvsim.sandbox.restrictions.dynamicCodePackageAlwaysBlacklist
import org.deltacv.eocvsim.sandbox.restrictions.dynamicCodePackageBlacklist
import org.deltacv.eocvsim.sandbox.restrictions.dynamicCodePackageWhitelist
import java.io.ByteArrayOutputStream
import java.lang.ref.WeakReference
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * ClassLoader for loading classes from a plugin jar file
 * @param pluginJar the jar file of the plugin
 * @param classpath additional classpath that the plugin may require
 * @param pluginLoader the plugin loader that is handling this plugin
 */
class PluginClassLoader(
    private val pluginJar: File,
    val classpath: List<File>,
    val pluginLoader: PluginLoader
) : ClassLoader(), PluginContextHolder {

    private var additionalZipFiles = mutableListOf<WeakReference<ZipFile>>()

    private var zipFiles = mutableMapOf<File, ZipFile>()

    private var classpathCacheLock = Any()
    private var classpathCache = mutableMapOf<String, File>()

    private val zipFile = try {
        ZipFile(pluginJar)
    } catch (e: Exception) {
        throw IOException("Failed to open plugin JAR file", e)
    }

    private val loadedClasses = ConcurrentHashMap<String, Class<*>>()

    private fun loadClass(entry: ZipEntry, zipFile: ZipFile = this.zipFile): Class<*> {
        val name = entry.name.removeFromEnd(".class").replace('/', '.')

        zipFile.getInputStream(entry).use { inStream ->
            ByteArrayOutputStream().use { outStream ->
                SysUtil.copyStream(inStream, outStream)
                val bytes = outStream.toByteArray()

                if (!pluginLoader.hasSuperAccess)
                    MethodCallByteCodeChecker(bytes, dynamicCodeMethodBlacklist)

                val clazz = defineClass(name, bytes, 0, bytes.size)
                loadedClasses[name] = clazz

                return clazz
            }
        }
    }

    override fun findClass(name: String) = loadedClasses[name] ?: loadClass(name, false)

    /**
     * Load a class from the plugin jar file
     * @param name the name of the class to load
     * @return the loaded class
     */
    fun loadClassStrict(name: String): Class<*> {
        return loadClass(zipFile.getEntry(name.replace('.', '/') + ".class") ?: throw ClassNotFoundException(name))
    }

    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        synchronized(getClassLoadingLock(name)) {
            var clazz = loadedClasses[name] ?: findLoadedClass(name)

            try {
                if (clazz == null) {
                    // 1) ALWAYS deny (no exceptions)
                    for (pkg in dynamicCodePackageAlwaysBlacklist) {
                        if (name.startsWith(pkg)) {
                            throw IllegalAccessError("Usage of $name is always forbidden for plugins")
                        }
                    }

                    // 2) Super access skips everything else
                    if (!pluginLoader.hasSuperAccess) {

                        // 3) Exact class deny (precision kill)
                        for (cls in dynamicCodeExactMatchBlacklist) {
                            if (name == cls) {
                                throw IllegalAccessError("Usage of $name is forbidden for plugins")
                            }
                        }

                        // 4) Whitelist gate
                        var whitelisted = false
                        for (pkg in dynamicCodePackageWhitelist) {
                            if (inPackage(name, pkg)) {
                                whitelisted = true
                                break
                            }
                        }

                        if (!whitelisted) {
                            throw IllegalAccessError("Plugins are not whitelisted to use $name")
                        }

                        // 5) Sub-package blacklist (overrides whitelist)
                        for (pkg in dynamicCodePackageBlacklist) {
                            if (inPackage(name, pkg)) {
                                throw IllegalAccessError("Plugins are blacklisted from using $name")
                            }
                        }
                    }

                    val parentLoader = parent ?: getSystemClassLoader()
                    clazz = parentLoader.loadClass(name)
                }
            } catch (e: Throwable) {
                if (e !is ClassNotFoundException && e !is IllegalAccessError) {
                    throw e
                }
                clazz = try {
                    loadClassStrict(name)
                } catch (_: Throwable) {
                    if (e is IllegalAccessError) throw e
                    val classpathClass = classFromClasspath(name)
                    classpathClass ?: throw e
                }
            }

            if (resolve) resolveClass(clazz)
            return clazz!!
        }
    }

    private fun inPackage(className: String, pkg: String): Boolean {
        return className == pkg || className.startsWith("$pkg.")
    }

    override fun getResourceAsStream(name: String): InputStream? {
        val entry = zipFile.getEntry(name)

        if (entry != null) {
            try {
                return zipFile.getInputStream(entry)
            } catch (_: IOException) {
            }
        } else {
            // Try to find the resource inside the classpath
            resourceAsStreamFromClasspath(name)?.let { return it }
        }

        return super.getResourceAsStream(name)
    }

    override fun getResource(name: String): URL? {
        // Try to find the resource inside the plugin JAR
        val entry = zipFile.getEntry(name)

        if (entry != null) {
            // Construct a URL for the resource inside the plugin JAR
            return URI.create("jar:file:${pluginJar.absolutePath}!/$name").toURL()
        } else {
            resourceFromClasspath(name)?.let { return it }
        }

        // Fallback to the parent classloader if not found in the plugin JAR
        return super.getResource(name)
    }

    /**
     * Get a resource from the classpath specified in the constructor
     */
    fun resourceAsStreamFromClasspath(name: String): InputStream? {
        return resourceFromClasspath(name)?.openStream()
    }

    /**
     * Get a resource from the classpath specified in the constructor
     */
    fun resourceFromClasspath(name: String): URL? {
        fun resFromJarFile(file: File): URL? {
            if (file == pluginJar) return null

            try {
                val zipFile = zipFiles[file] ?: ZipFile(file)
                zipFiles[file] = zipFile

                zipFile.getEntry(name) ?: return null

                val packages = name.split("/")

                val firstPackage = if (packages.size > 3)
                    packages[0] + "." + packages[1] + "." + packages[3]
                else if (packages.size > 2)
                    packages[0] + "." + packages[1]
                else name

                synchronized(classpathCacheLock) {
                    classpathCache[firstPackage] = file
                }

                try {
                    return URI("jar:file:${file.absolutePath}!/$name").toURL()
                } catch (_: Exception) {
                }
            } catch (_: Exception) {
            }

            return null
        }

        val cache = synchronized(classpathCacheLock) {
            classpathCache.filterKeys { name.contains(it.replace("/", ".")) }
        }

        for ((cacheName, file) in cache) {
            if (name.contains(cacheName)) {
                val res = resFromJarFile(file)
                if (res != null) {
                    return res
                }
            }
        }

        for (file in classpath) {
            val res = resFromJarFile(file)
            if (res != null) {
                return res
            }
        }

        return null
    }

    /**
     * Load a class from the classpath specified in the constructor
     */
    fun classFromClasspath(className: String): Class<*>? {
        fun classFromJarFile(file: File): Class<*>? {
            if (file == pluginJar) return null

            try {
                val zipFile = zipFiles[file] ?: ZipFile(file)
                zipFiles[file] = zipFile

                val entry = zipFile.getEntry(className.replace('.', '/') + ".class") ?: return null

                val packages = className.split(".")

                val firstPackage = if (packages.size > 3)
                    packages[0] + "." + packages[1] + "." + packages[3]
                else if (packages.size > 2)
                    packages[0] + "." + packages[1]
                else className

                synchronized(classpathCacheLock) {
                    classpathCache[firstPackage] = file
                }

                return loadClass(entry, zipFile = zipFile)
            } catch (_: Exception) {
            }

            return null
        }

        val cache = synchronized(classpathCacheLock) {
            classpathCache.filterKeys { className.contains(it) }
        }

        for ((name, file) in cache) {
            if (className.contains(name)) {
                val clazz = classFromJarFile(file)
                if (clazz != null) {
                    return clazz
                }
            }
        }

        for (file in classpath) {
            val clazz = classFromJarFile(file)
            if (clazz != null) return clazz
        }

        return null
    }

    fun close() {
        zipFile.close()
        for (ref in additionalZipFiles) {
            ref.get()?.close()
        }
        for ((_, zipFile) in zipFiles) {
            zipFile.close()
        }
    }

    override fun toString() = "PluginClassLoader@\"${pluginJar.name}\""

    override val pluginContext by lazy { PluginContext(pluginLoader) }
}
