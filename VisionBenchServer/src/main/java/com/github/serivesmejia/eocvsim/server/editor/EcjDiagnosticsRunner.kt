/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.server.editor

import com.github.serivesmejia.eocvsim.pipeline.compiled.CompiledPipelineManager
import com.github.serivesmejia.eocvsim.pipeline.compiled.PipelineStandardFileManager
import com.github.serivesmejia.eocvsim.util.SysUtil
import com.github.serivesmejia.eocvsim.util.compiler.compiler
import org.deltacv.common.util.loggerForThis
import java.io.File
import java.io.PrintWriter
import java.io.Writer
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.Locale
import javax.tools.Diagnostic
import javax.tools.DiagnosticListener
import javax.tools.JavaFileObject
import javax.tools.SimpleJavaFileObject
import javax.tools.StandardLocation

/**
 * Runs ECJ compilation checks for the active workspace, optionally overriding an unsaved buffer in memory.
 */
object EcjDiagnosticsRunner {

    private val logger by loggerForThis()
    private val IGNORED_DIRS = setOf(".git", ".gradle", ".idea", ".vscode", "build", "out", "bin")

    private val diagClassesDir: File by lazy {
        File(CompiledPipelineManager.COMPILER_FOLDER, "editor_diag_classes").apply { mkdirs() }
    }

    fun check(
        workspaceDir: File,
        overridePath: String? = null,
        overrideContent: String? = null
    ): EditorDiagnosticsResult {
        val javac = compiler.javaCompiler
        val javaFiles = collectJavaFiles(workspaceDir)
        val normalizedOverride = overridePath?.replace('\\', '/')?.trimStart('/')

        val diagnostics = ArrayList<EditorDiagnosticItem>()
        val listener = DiagnosticListener<JavaFileObject> { d ->
            val srcName = d.source?.name ?: ""
            val relPath = resolveRelativePath(workspaceDir, srcName)
            val severity = when (d.kind) {
                Diagnostic.Kind.ERROR -> "error"
                Diagnostic.Kind.WARNING, Diagnostic.Kind.MANDATORY_WARNING -> "warning"
                else -> "info"
            }
            val line = d.lineNumber.toInt().coerceAtLeast(1)
            val col = d.columnNumber.toInt().coerceAtLeast(1)
            val span = if (d.endPosition > d.startPosition && d.startPosition >= 0) {
                (d.endPosition - d.startPosition).toInt().coerceIn(1, 80)
            } else 1
            diagnostics.add(
                EditorDiagnosticItem(
                    file = relPath,
                    line = line,
                    column = col,
                    endColumn = col + span,
                    severity = severity,
                    message = d.getMessage(Locale.getDefault())
                )
            )
        }

        val diagOutDir = java.nio.file.Files.createTempDirectory("editor_diag_classes_").toFile()
        val stdManager = javac.getStandardFileManager(listener, Locale.getDefault(), StandardCharsets.UTF_8)
        val fileManager = PipelineStandardFileManager(stdManager)
        try {
            fileManager.sourcePath = Collections.singleton(workspaceDir)
            stdManager.setLocation(StandardLocation.CLASS_OUTPUT, Collections.singletonList(diagOutDir))

            val compilationUnits = ArrayList<JavaFileObject>()
            var overrideInjected = false

            for (f in javaFiles) {
                val rel = SysUtil.getRelativePath(workspaceDir, f).path.replace('\\', '/')
                if (normalizedOverride != null && overrideContent != null && rel == normalizedOverride) {
                    compilationUnits.add(InMemoryJavaSource(f.toURI(), overrideContent))
                    overrideInjected = true
                } else {
                    fileManager.getJavaFileObjects(f).forEach { compilationUnits.add(it) }
                }
            }

            if (!overrideInjected && normalizedOverride != null && overrideContent != null && normalizedOverride.endsWith(".java")) {
                val virtualFile = File(workspaceDir, normalizedOverride)
                compilationUnits.add(InMemoryJavaSource(virtualFile.toURI(), overrideContent))
            }

            if (compilationUnits.isEmpty()) {
                return EditorDiagnosticsResult(ok = true, diagnostics = emptyList())
            }

            val args = listOf("-source", "1.8", "-target", "1.8", "-encoding", "UTF-8", "-proc:none")
            val sinkWriter = PrintWriter(Writer.nullWriter())
            val ok = runCatching {
                javac.getTask(sinkWriter, fileManager, listener, args, null, compilationUnits).call()
            }.onFailure {
                logger.warn("Diagnostic compile failed", it)
            }.getOrDefault(false)

            return EditorDiagnosticsResult(ok = ok, diagnostics = diagnostics)
        } finally {
            runCatching { fileManager.close() }
            runCatching { stdManager.close() }
            runCatching { diagOutDir.deleteRecursively() }
        }
    }

    private fun collectJavaFiles(dir: File): List<File> {
        val out = ArrayList<File>()
        if (!dir.exists() || !dir.isDirectory) return out
        dir.walkTopDown()
            .onEnter { d -> d == dir || d.name !in IGNORED_DIRS }
            .filter { it.isFile && it.name.endsWith(".java", ignoreCase = true) }
            .forEach { out.add(it) }
        return out
    }

    private fun resolveRelativePath(root: File, sourceName: String): String {
        if (sourceName.isBlank()) return ""
        val f = runCatching {
            if (sourceName.startsWith("file:")) File(URI(sourceName)) else File(sourceName)
        }.getOrNull() ?: return sourceName
        return runCatching {
            SysUtil.getRelativePath(root, f).path.replace('\\', '/')
        }.getOrDefault(f.name)
    }

    private class InMemoryJavaSource(
        uri: URI,
        private val code: String
    ) : SimpleJavaFileObject(uri, JavaFileObject.Kind.SOURCE) {
        override fun getCharContent(ignoreEncodingErrors: Boolean): CharSequence = code
    }
}
