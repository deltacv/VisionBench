/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.server.editor

import com.fasterxml.jackson.annotation.JsonProperty

data class EditorCompletionItem(
    val label: String,
    val kind: String,
    val detail: String = "",
    val insertText: String = label,
    @get:JsonProperty("isSnippet")
    val isSnippet: Boolean = false,
    val sortText: String = label,
    val importLine: Int? = null,
    val importText: String? = null
)

data class EditorDiagnosticItem(
    val file: String,
    val line: Int,
    val column: Int,
    val endColumn: Int,
    val severity: String,
    val message: String
)

data class EditorDiagnosticsResult(
    val ok: Boolean,
    val diagnostics: List<EditorDiagnosticItem>
)
