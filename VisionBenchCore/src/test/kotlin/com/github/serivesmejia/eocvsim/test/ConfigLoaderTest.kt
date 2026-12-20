/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.test

import com.github.serivesmejia.eocvsim.config.Config
import com.github.serivesmejia.eocvsim.config.ConfigLoader
import com.github.serivesmejia.eocvsim.config.SimTheme
import com.github.serivesmejia.eocvsim.pipeline.PipelineFps
import com.github.serivesmejia.eocvsim.pipeline.PipelineTimeout
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import java.io.FileNotFoundException
import java.nio.file.Files

class ConfigLoaderTest : StringSpec({

    "ConfigLoader saves and loads Config round-trip" {
        val tempDir = Files.createTempDirectory("visionbench-config-test").toFile()
        try {
            val configFile = tempDir.resolve("test_config.json")
            val loader = ConfigLoader()

            val original = Config().apply {
                simTheme = SimTheme.Light
                pipelineMaxFps = PipelineFps.HIGH
                pipelineTimeout = PipelineTimeout.HIGH
                pauseOnImages = false
                showFpsMeter = false
                webcamOpenTimeoutSec = 12.5
                flags["customFlag"] = true
            }

            loader.saveToFile(configFile, original)
            val loaded = loader.loadFromFile(configFile)

            loaded shouldNotBe null
            loaded!!.simTheme shouldBe SimTheme.Light
            loaded.pipelineMaxFps shouldBe PipelineFps.HIGH
            loaded.pipelineTimeout shouldBe PipelineTimeout.HIGH
            loaded.pauseOnImages shouldBe false
            loaded.showFpsMeter shouldBe false
            loaded.webcamOpenTimeoutSec shouldBe 12.5
            loaded.getFlag("customFlag") shouldBe true
        } finally {
            tempDir.deleteRecursively()
        }
    }

    "ConfigLoader throws FileNotFoundException when file does not exist" {
        val tempDir = Files.createTempDirectory("visionbench-config-missing").toFile()
        try {
            val missingFile = tempDir.resolve("does_not_exist.json")
            shouldThrow<FileNotFoundException> {
                ConfigLoader().loadFromFile(missingFile)
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    "ConfigLoader returns null on empty or malformed JSON" {
        val tempDir = Files.createTempDirectory("visionbench-config-invalid").toFile()
        try {
            val emptyFile = tempDir.resolve("empty.json").apply { writeText("   ") }
            val malformedFile = tempDir.resolve("bad.json").apply { writeText("{ not valid json") }

            val loader = ConfigLoader()
            loader.loadFromFile(emptyFile) shouldBe null
            loader.loadFromFile(malformedFile) shouldBe null
        } finally {
            tempDir.deleteRecursively()
        }
    }
})
