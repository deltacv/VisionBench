/*
 * Copyright (c) 2027 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.test

import com.github.serivesmejia.eocvsim.EOCVSim
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import java.io.File
import java.nio.file.Files

class DevPluginResolutionTest : StringSpec({

    "resolveDevPlugins combines CLI paths and system property, deduplicates, and canonicalizes" {
        val tempDir = Files.createTempDirectory("visionbench-devplugin-test").toFile()
        try {
            val pluginA = tempDir.resolve("plugin-a.jar").apply { writeText("a") }.canonicalFile
            val pluginB = tempDir.resolve("plugin-b.jar").apply { writeText("b") }.canonicalFile

            val resolved = EOCVSim.Parameters.resolveDevPlugins(
                cliPaths = listOf(pluginA.absolutePath, "  "),
                sysProp = "${pluginA.absolutePath}${File.pathSeparator}${pluginB.absolutePath}"
            )

            resolved shouldContainExactly listOf(pluginA, pluginB)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    "resolveDevPlugins rejects missing files and directories" {
        val tempDir = Files.createTempDirectory("visionbench-devplugin-invalid").toFile()
        try {
            shouldThrow<IllegalArgumentException> {
                EOCVSim.Parameters.resolveDevPlugins(
                    cliPaths = listOf(tempDir.resolve("does-not-exist.jar").absolutePath),
                    sysProp = null
                )
            }

            shouldThrow<IllegalArgumentException> {
                EOCVSim.Parameters.resolveDevPlugins(
                    cliPaths = listOf(tempDir.absolutePath),
                    sysProp = null
                )
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }
})
