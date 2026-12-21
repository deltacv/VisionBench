/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.test

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.deltacv.eocvsim.sandbox.nio.SandboxFileSystem
import org.deltacv.eocvsim.sandbox.nio.SandboxPath
import org.deltacv.eocvsim.sandbox.restrictions.dynamicCodeExactMatchBlacklist
import org.deltacv.eocvsim.sandbox.restrictions.dynamicCodeMethodBlacklist
import org.deltacv.eocvsim.sandbox.restrictions.dynamicCodePackageBlacklist
import org.deltacv.eocvsim.sandbox.restrictions.dynamicCodePackageWhitelist
import org.deltacv.eocvsim.sandbox.restrictions.MethodCallByteCodeChecker
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import java.io.ByteArrayInputStream
import java.nio.file.ClosedFileSystemException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.ProviderMismatchException
import java.nio.file.StandardOpenOption

class SandboxFileSystemTest : StringSpec({

    "SandboxFileSystem directory mode supports ergonomic I/O helpers and containment" {
        val tempDir = Files.createTempDirectory("visionbench-sandbox-test")
        try {
            val fs = SandboxFileSystem.fromDirectory(
                rootDirectory = tempDir,
                scopeId = "test-scope",
                readOnlyPaths = setOf("eocvsim_workspace.json")
            )

            try {
                fs.isOpen shouldBe true
                val p = fs.writeText("plugin_graphs/sub/pipeline.graph", "hello graph", createParents = true)
                (p is SandboxPath) shouldBe true
                p.toString() shouldNotContain tempDir.toString()
                fs.readText("plugin_graphs\\sub\\pipeline.graph") shouldBe "hello graph"

                fs.copyFromStream(ByteArrayInputStream("abc".toByteArray()), "assets/icon.bin")
                fs.readAllBytes("/assets/icon.bin").decodeToString() shouldBe "abc"

                val files = fs.listFiles("/", recursive = true, extension = "graph").map { it.toString() }
                files.shouldContainExactlyInAnyOrder("/plugin_graphs/sub/pipeline.graph")

                fs.exists("plugin_graphs/sub/pipeline.graph") shouldBe true
                fs.isRegularFile("plugin_graphs/sub/pipeline.graph") shouldBe true
                fs.isDirectory("plugin_graphs/sub") shouldBe true

                fs.deleteRecursively("plugin_graphs") shouldBe true
                fs.exists("plugin_graphs") shouldBe false
            } finally {
                fs.close()
            }

            // Default filesystem must remain open after closing directory-mode sandbox
            FileSystems.getDefault().isOpen shouldBe true
            shouldThrow<ClosedFileSystemException> {
                fs.exists("assets/icon.bin")
            }
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    "SandboxPath and SandboxFileSystem reject traversal, host paths, symlinks, root deletion, and cross-fs paths" {
        val tempDir = Files.createTempDirectory("visionbench-sandbox-sec")
        val otherDir = Files.createTempDirectory("visionbench-sandbox-other")
        try {
            val fs = SandboxFileSystem.fromDirectory(
                rootDirectory = tempDir,
                scopeId = "sec-scope",
                readOnlyPaths = setOf("eocvsim_workspace.json")
            )
            val otherFs = SandboxFileSystem.fromDirectory(otherDir, "other-scope")

            try {
                shouldThrow<InvalidPathException> { fs.getPath("bad\u0000name") }
                shouldThrow<SecurityException> { fs.getPath("C:\\Windows\\System32") }
                shouldThrow<SecurityException> { fs.getPath("D:/secret.txt") }
                shouldThrow<SecurityException> { fs.getPath("\\\\server\\share\\file") }
                shouldThrow<SecurityException> { fs.getPath("a/../../b") }
                shouldThrow<SecurityException> { fs.getPath("/../etc/passwd") }
                shouldThrow<SecurityException> { fs.getPath("/").resolve("../..") }

                fs.getPath("/").parent shouldBe null
                fs.getPath("/").toString() shouldBe "/"

                shouldThrow<SecurityException> { fs.delete("/") }
                shouldThrow<SecurityException> { fs.deleteRecursively("/") }

                shouldThrow<UnsupportedOperationException> { fs.getPath("a.txt").toFile() }
                shouldThrow<UnsupportedOperationException> { fs.getPath("a.txt").toUri() }
                shouldThrow<UnsupportedOperationException> { fs.provider() }
                shouldThrow<UnsupportedOperationException> { fs.newWatchService() }

                // Cross-filesystem rejection
                val foreignPath = otherFs.getPath("a.txt")
                shouldThrow<ProviderMismatchException> { fs.exists(foreignPath) }
                shouldThrow<ProviderMismatchException> { fs.exists(tempDir.resolve("a.txt")) }

                // Read-only manifest protection
                Files.writeString(tempDir.resolve("eocvsim_workspace.json"), "{}")
                fs.exists("eocvsim_workspace.json") shouldBe true
                fs.readText("eocvsim_workspace.json") shouldBe "{}"

                shouldThrow<SecurityException> { fs.writeText("eocvsim_workspace.json", "{\"hack\":true}") }
                shouldThrow<SecurityException> { fs.writeText("./eocvsim_workspace.json", "{}") }
                shouldThrow<SecurityException> { fs.delete("eocvsim_workspace.json") }
                shouldThrow<SecurityException> {
                    fs.newOutputStream("eocvsim_workspace.json", StandardOpenOption.WRITE)
                }

                // Symlink escape protection (best-effort if OS permits symlink creation without admin)
                val outsideTarget = otherDir.resolve("outside.txt").apply {
                    Files.writeString(this, "secret")
                }
                val linkResult = runCatching {
                    Files.createSymbolicLink(tempDir.resolve("escape_link"), otherDir)
                }
                if (linkResult.isSuccess) {
                    shouldThrow<SecurityException> {
                        fs.readText("escape_link/outside.txt")
                    }
                    shouldThrow<SecurityException> {
                        fs.writeText("escape_link/new.txt", "nope", createParents = false)
                    }
                }
                outsideTarget.toFile().delete()
            } finally {
                fs.close()
                otherFs.close()
            }
        } finally {
            tempDir.toFile().deleteRecursively()
            otherDir.toFile().deleteRecursively()
        }
    }

    "DynamicCodeRestrictions and MethodCallByteCodeChecker allow safe NIO types and block host NIO escapes" {
        ("java.nio" in dynamicCodePackageWhitelist) shouldBe true
        ("java.io.InputStream" in dynamicCodePackageWhitelist) shouldBe true
        ("java.io.OutputStream" in dynamicCodePackageWhitelist) shouldBe true
        ("java.nio.file" in dynamicCodePackageBlacklist) shouldBe false
        ("java.nio.file.spi" in dynamicCodePackageBlacklist) shouldBe true

        ("java.nio.file.Files" in dynamicCodeExactMatchBlacklist) shouldBe true
        ("java.nio.file.Paths" in dynamicCodeExactMatchBlacklist) shouldBe true
        ("java.nio.file.FileSystems" in dynamicCodeExactMatchBlacklist) shouldBe true

        ("java.nio.file.Path#of" in dynamicCodeMethodBlacklist) shouldBe true
        ("java.nio.file.Path#toFile" in dynamicCodeMethodBlacklist) shouldBe true
        ("java.nio.file.FileSystem#provider" in dynamicCodeMethodBlacklist) shouldBe true

        // Build synthetic bytecode calling safe Path#getFileName -> passes
        val safeBytes = buildSyntheticMethodCall(
            ownerInternal = "java/nio/file/Path",
            methodName = "getFileName",
            descriptor = "()Ljava/nio/file/Path;",
            isInterface = true,
            opcode = Opcodes.INVOKEINTERFACE
        )
        MethodCallByteCodeChecker(safeBytes, dynamicCodeMethodBlacklist)

        // Build synthetic bytecode calling Path#of -> fails
        val forbiddenPathOf = buildSyntheticMethodCall(
            ownerInternal = "java/nio/file/Path",
            methodName = "of",
            descriptor = "(Ljava/lang/String;[Ljava/lang/String;)Ljava/nio/file/Path;",
            isInterface = true,
            opcode = Opcodes.INVOKESTATIC
        )
        shouldThrow<IllegalAccessError> {
            MethodCallByteCodeChecker(forbiddenPathOf, dynamicCodeMethodBlacklist)
        }

        // Build synthetic bytecode calling Path#toFile -> fails
        val forbiddenToFile = buildSyntheticMethodCall(
            ownerInternal = "java/nio/file/Path",
            methodName = "toFile",
            descriptor = "()Ljava/io/File;",
            isInterface = true,
            opcode = Opcodes.INVOKEINTERFACE
        )
        shouldThrow<IllegalAccessError> {
            MethodCallByteCodeChecker(forbiddenToFile, dynamicCodeMethodBlacklist)
        }
    }
})

private fun buildSyntheticMethodCall(
    ownerInternal: String,
    methodName: String,
    descriptor: String,
    isInterface: Boolean,
    opcode: Int
): ByteArray {
    val cw = ClassWriter(0)
    cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "test/SyntheticPluginProbe", null, "java/lang/Object", null)
    val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "probe", "()V", null, null)
    mv.visitCode()
    mv.visitMethodInsn(opcode, ownerInternal, methodName, descriptor, isInterface)
    mv.visitInsn(Opcodes.RETURN)
    mv.visitMaxs(4, 1)
    mv.visitEnd()
    cw.visitEnd()
    return cw.toByteArray()
}
