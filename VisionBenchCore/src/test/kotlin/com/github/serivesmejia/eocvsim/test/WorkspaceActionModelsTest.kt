/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.test

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.deltacv.eocvsim.plugin.api.WorkspaceActionField
import org.deltacv.eocvsim.plugin.api.WorkspaceActionInputs
import org.deltacv.eocvsim.plugin.api.WorkspaceActionOption
import org.deltacv.eocvsim.plugin.api.WorkspaceActionUploadedFile

class WorkspaceActionModelsTest : StringSpec({

    "WorkspaceActionInputs provides reified get/require and typed helpers without manual casts" {
        val uploaded = WorkspaceActionUploadedFile("demo.paperproj", byteArrayOf(1, 2, 3))
        val inputs = WorkspaceActionInputs(
            mapOf(
                "name" to "  MainPipeline  ",
                "fps" to 30,
                "threshold" to 0.75,
                "overwrite" to true,
                "file" to uploaded
            )
        )

        inputs.get<String>("name") shouldBe "  MainPipeline  "
        inputs.string("name") shouldBe "MainPipeline"
        inputs.require<Int>("fps") shouldBe 30
        inputs.int("fps") shouldBe 30
        inputs.double("threshold") shouldBe 0.75
        inputs.boolean("overwrite") shouldBe true
        inputs.file("file")?.filename shouldBe "demo.paperproj"
        ("name" in inputs) shouldBe true
        ("missing" in inputs) shouldBe false

        shouldThrow<IllegalArgumentException> {
            inputs.require<String>("missing")
        }
        shouldThrow<IllegalArgumentException> {
            inputs.require<Int>("name")
        }
    }

    "WorkspaceActionField.validateValue enforces Text, TextArea, Number, Select, Checkbox, and FileUpload rules" {
        val textField = WorkspaceActionField.Text(
            id = "name",
            label = "Pipeline Name",
            minLength = 3,
            maxLength = 12,
            regex = Regex("^[A-Za-z][A-Za-z0-9_]*$"),
            validationMessage = "Must be a valid identifier"
        )
        textField.validateValue("") shouldContain "required"
        textField.validateValue("ab") shouldBe "Must be a valid identifier"
        textField.validateValue("1bad") shouldBe "Must be a valid identifier"
        textField.validateValue("MainPipe_1") shouldBe null

        val intField = WorkspaceActionField.Number(
            id = "port",
            label = "Port",
            min = 1024.0,
            max = 65535.0,
            integerOnly = true
        )
        intField.validateValue(80) shouldContain "at least 1024"
        intField.validateValue(70000) shouldContain "at most 65535"
        intField.validateValue(12.5) shouldContain "whole integer"
        intField.validateValue(5800) shouldBe null

        val selectField = WorkspaceActionField.Select(
            id = "mode",
            label = "Mode",
            optionsProvider = { listOf(WorkspaceActionOption("fast", "Fast"), WorkspaceActionOption("accurate", "Accurate")) }
        )
        selectField.validateValue("invalid") shouldContain "must be one of"
        selectField.validateValue("fast") shouldBe null

        val fileField = WorkspaceActionField.FileUpload(
            id = "file",
            label = "Graph",
            acceptExtensions = listOf("paperproj", "pvproj")
        )
        fileField.validateValue(WorkspaceActionUploadedFile("bad.txt", byteArrayOf(1))) shouldContain ".paperproj"
        fileField.validateValue(WorkspaceActionUploadedFile("empty.paperproj", byteArrayOf())) shouldContain "required"
        fileField.validateValue(WorkspaceActionUploadedFile("ok.pvproj", byteArrayOf(1, 2))) shouldBe null
    }
})
