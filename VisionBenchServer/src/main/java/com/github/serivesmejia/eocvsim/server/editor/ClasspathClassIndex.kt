/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.server.editor

import com.github.serivesmejia.eocvsim.pipeline.compiled.PipelineStandardFileManager
import java.io.File
import java.util.jar.JarFile

/**
 * Lazy, lightweight index of packages and class names on the simulator classpath.
 * Used for import and class-name suggestions without loading classes into the JVM.
 */
object ClasspathClassIndex {

    val COMMON_PACKAGES = listOf(
        "java.lang",
        "java.util",
        "org.opencv.core",
        "org.opencv.imgproc",
        "org.opencv.imgcodecs",
        "org.openftc.easyopencv",
        "org.firstinspires.ftc.robotcore.external"
    )

    private val packageIndex: Map<String, List<String>> by lazy { buildPackageIndex() }

    fun classesInPackage(pkg: String): List<String> = packageIndex[pkg].orEmpty()

    fun findClasses(prefix: String, limit: Int = 50): List<Pair<String, String>> {
        if (prefix.isBlank()) return emptyList()
        val exactStarts = ArrayList<Pair<String, String>>()
        for ((pkg, classes) in packageIndex) {
            for (cls in classes) {
                if (cls.startsWith(prefix, ignoreCase = true)) {
                    exactStarts.add(cls to "$pkg.$cls")
                }
            }
        }
        return exactStarts.sortedBy { it.first }.take(limit)
    }

    fun findExactClass(simpleName: String, workspaceDir: File? = null): List<String> {
        if (simpleName.isBlank()) return emptyList()
        val out = LinkedHashSet<String>()
        for ((simple, fqn) in findWorkspaceClasses(workspaceDir)) {
            if (simple == simpleName) out.add(fqn)
        }
        for ((pkg, classes) in packageIndex) {
            if (simpleName in classes) {
                out.add("$pkg.$simpleName")
            }
        }
        return out.sortedWith(
            compareBy<String> { pkg ->
                val p = pkg.substringBeforeLast('.', "")
                when {
                    p in COMMON_PACKAGES -> 0
                    p.startsWith("org.opencv.") || p.startsWith("org.openftc.") -> 1
                    else -> 2
                }
            }.thenBy { it }
        )
    }

    fun findWorkspaceClasses(workspaceDir: File?): List<Pair<String, String>> {
        if (workspaceDir == null || !workspaceDir.exists() || !workspaceDir.isDirectory) return emptyList()
        val ignored = setOf(".git", ".gradle", ".idea", ".vscode", "build", "out", "bin")
        val pkgRegex = Regex("""^\s*package\s+([A-Za-z0-9_.]+)\s*;""", RegexOption.MULTILINE)
        val out = ArrayList<Pair<String, String>>()
        workspaceDir.walkTopDown()
            .onEnter { d -> d == workspaceDir || d.name !in ignored }
            .filter { it.isFile && it.name.endsWith(".java", ignoreCase = true) }
            .forEach { file ->
                val simple = file.nameWithoutExtension
                val head = runCatching { file.bufferedReader().use { r -> r.readLines().take(25).joinToString("\n") } }.getOrDefault("")
                val pkg = pkgRegex.find(head)?.groupValues?.get(1).orEmpty()
                val fqn = if (pkg.isEmpty()) simple else "$pkg.$simple"
                out.add(simple to fqn)
            }
        return out
    }

    fun subPackagesOf(pkgPrefix: String, memberPrefix: String): List<String> {
        val searchPrefix = if (pkgPrefix.isEmpty()) memberPrefix else "$pkgPrefix."
        val seen = HashSet<String>()
        val result = ArrayList<String>()
        for (pkg in packageIndex.keys) {
            if (!pkg.startsWith(searchPrefix, ignoreCase = true)) continue
            val nextSeg = pkg.substring(searchPrefix.length).substringBefore('.')
            if (nextSeg.isNotEmpty() && nextSeg.startsWith(memberPrefix, ignoreCase = true) && seen.add(nextSeg)) {
                result.add(nextSeg)
            }
        }
        return result.sorted()
    }

    private fun buildPackageIndex(): Map<String, List<String>> {
        val map = HashMap<String, MutableSet<String>>()
        val cpFiles = LinkedHashSet<File>()
        cpFiles.addAll(PipelineStandardFileManager.classpath)
        for (entry in System.getProperty("java.class.path", "").split(File.pathSeparator)) {
            if (entry.isNotBlank()) cpFiles.add(File(entry))
        }

        for (file in cpFiles) {
            if (!file.exists() || !file.isFile || !file.name.endsWith(".jar", ignoreCase = true)) continue
            runCatching {
                JarFile(file).use { jar ->
                    val entries = jar.entries()
                    while (entries.hasMoreElements()) {
                        val name = entries.nextElement().name
                        if (!name.endsWith(".class") || name.contains('$') || name.startsWith("META-INF/")) continue
                        val lastSlash = name.lastIndexOf('/')
                        if (lastSlash <= 0) continue
                        val pkg = name.substring(0, lastSlash).replace('/', '.')
                        val cls = name.substring(lastSlash + 1, name.length - 6)
                        if (cls != "package-info" && cls != "module-info") {
                            map.getOrPut(pkg) { HashSet() }.add(cls)
                        }
                    }
                }
            }
        }

        val coreClasses = mapOf(
            "java.lang" to listOf(
                "String", "Object", "Math", "System", "Integer", "Double", "Float",
                "Boolean", "Long", "StringBuilder", "Exception", "RuntimeException",
                "Override", "Runnable", "Thread"
            ),
            "java.util" to listOf(
                "List", "ArrayList", "Map", "HashMap", "Set", "HashSet",
                "Collections", "Arrays", "Optional"
            )
        )
        for ((pkg, classes) in coreClasses) {
            map.getOrPut(pkg) { HashSet() }.addAll(classes)
        }

        return map.mapValues { (_, v) -> v.sorted() }
    }
}
