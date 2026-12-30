/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.eocvsim.plugin.api

import org.deltacv.eocvsim.sandbox.nio.SandboxFileSystem
import javax.swing.Icon
import kotlin.math.floor

/**
 * Option entry for [WorkspaceActionField.Select], decoupling internal [value] from display [label].
 */
data class WorkspaceActionOption(
    val value: String,
    val label: String = value
)

/**
 * Declarative, UI-agnostic input field requested by a [WorkspaceActionDescriptor]
 * or [PipelineManagerApi.PipelineActionDescriptor].
 * Rendered natively by Swing in Desktop and by Svelte in the Web UI.
 */
sealed class WorkspaceActionField {
    abstract val id: String
    abstract val label: String
    abstract val required: Boolean

    /**
     * Validates [value] against this field's constraints.
     * @return `null` if valid, or a human-readable error message otherwise.
     */
    fun validateValue(value: Any?): String? {
        val missing = when (value) {
            null -> true
            is String -> value.isBlank()
            is WorkspaceActionUploadedFile -> value.bytes.isEmpty()
            else -> false
        }
        if (required && missing) {
            return "Field '$label' is required."
        }
        if (missing) return null

        return when (this) {
            is Text -> validateTextBounds(value, minLength, maxLength, regex, validationMessage)
            is TextArea -> validateTextBounds(value, minLength, maxLength, null, null)
            is Number -> {
                val num = (value as? kotlin.Number)?.toDouble()
                    ?: return "Field '$label' must be a number."
                if (!num.isFinite()) return "Field '$label' must be a finite number."
                if (integerOnly && floor(num) != num) {
                    return "Field '$label' must be a whole integer."
                }
                if (num < min) {
                    return "Field '$label' must be at least ${formatBound(min)}."
                }
                if (num > max) {
                    return "Field '$label' must be at most ${formatBound(max)}."
                }
                null
            }
            is Select -> {
                val str = value as? String ?: return "Field '$label' must be a string."
                val resolved = resolvedOptions()
                if (resolved.isNotEmpty() && resolved.none { it.value == str }) {
                    return "Field '$label' must be one of: ${resolved.joinToString(", ") { it.label }}."
                }
                null
            }
            is Checkbox -> {
                if (value !is Boolean) "Field '$label' must be a boolean." else null
            }
            is FileUpload -> {
                val file = value as? WorkspaceActionUploadedFile ?: return "Field '$label' must be a file."
                if (acceptExtensions.isNotEmpty()) {
                    val allowed = acceptExtensions.map { it.trimStart('.').lowercase() }.toSet()
                    val ext = file.filename.substringAfterLast('.', "").lowercase()
                    if (ext !in allowed) {
                        return "File '${file.filename}' must have extension: ${allowed.joinToString(", ") { ".$it" }}."
                    }
                }
                null
            }
        }
    }

    private fun validateTextBounds(
        value: Any?,
        minLength: Int,
        maxLength: Int,
        regex: Regex?,
        validationMessage: String?
    ): String? {
        val str = value as? String ?: return "Field '$label' must be text."
        if (str.length < minLength) {
            return validationMessage ?: "Field '$label' must be at least $minLength characters."
        }
        if (str.length > maxLength) {
            return validationMessage ?: "Field '$label' must be at most $maxLength characters."
        }
        if (regex != null && !regex.matches(str)) {
            return validationMessage ?: "Field '$label' has an invalid format."
        }
        return null
    }

    private fun formatBound(v: Double): String =
        if (floor(v) == v && v.isFinite()) v.toLong().toString() else v.toString()

    data class Text(
        override val id: String,
        override val label: String,
        val placeholder: String = "",
        val defaultValue: String = "",
        override val required: Boolean = true,
        val minLength: Int = 0,
        val maxLength: Int = Int.MAX_VALUE,
        val regex: Regex? = null,
        val validationMessage: String? = null
    ) : WorkspaceActionField()

    data class TextArea(
        override val id: String,
        override val label: String,
        val placeholder: String = "",
        val defaultValue: String = "",
        val rows: Int = 4,
        val monospace: Boolean = false,
        override val required: Boolean = true,
        val minLength: Int = 0,
        val maxLength: Int = Int.MAX_VALUE
    ) : WorkspaceActionField()

    data class Number(
        override val id: String,
        override val label: String,
        val defaultValue: Double = 0.0,
        val min: Double = Double.NEGATIVE_INFINITY,
        val max: Double = Double.POSITIVE_INFINITY,
        val step: Double = 1.0,
        val integerOnly: Boolean = false,
        override val required: Boolean = true
    ) : WorkspaceActionField()

    data class Select(
        override val id: String,
        override val label: String,
        val options: List<WorkspaceActionOption> = emptyList(),
        val defaultValue: String = options.firstOrNull()?.value ?: "",
        override val required: Boolean = true,
        val optionsProvider: (() -> List<WorkspaceActionOption>)? = null
    ) : WorkspaceActionField() {
        constructor(
            id: String,
            label: String,
            options: List<String>,
            defaultValue: String = options.firstOrNull() ?: "",
            required: Boolean = true
        ) : this(
            id = id,
            label = label,
            options = options.map { WorkspaceActionOption(it, it) },
            defaultValue = defaultValue,
            required = required,
            optionsProvider = null
        )

        fun resolvedOptions(): List<WorkspaceActionOption> = optionsProvider?.invoke() ?: options
    }

    data class Checkbox(
        override val id: String,
        override val label: String,
        val defaultValue: Boolean = false,
        override val required: Boolean = false
    ) : WorkspaceActionField()

    data class FileUpload(
        override val id: String,
        override val label: String,
        val acceptExtensions: List<String> = emptyList(),
        override val required: Boolean = true
    ) : WorkspaceActionField()
}

/**
 * File payload passed to [WorkspaceActionDescriptor.onSubmit] for a [WorkspaceActionField.FileUpload].
 */
class WorkspaceActionUploadedFile(
    val filename: String,
    val bytes: ByteArray
)

/**
 * Typed accessor wrapper for validated inputs passed to [WorkspaceActionDescriptor.onSubmit].
 */
class WorkspaceActionInputs(
    @PublishedApi internal val values: Map<String, Any?>
) {
    inline fun <reified T> get(id: String): T? = values[id] as? T

    inline fun <reified T> require(id: String): T =
        get<T>(id) ?: throw IllegalArgumentException("Missing or invalid input '$id' (${T::class.simpleName})")

    fun string(id: String, default: String = ""): String =
        (values[id] as? String)?.trim() ?: default

    fun int(id: String, default: Int = 0): Int =
        (values[id] as? kotlin.Number)?.toInt() ?: default

    fun double(id: String, default: Double = 0.0): Double =
        (values[id] as? kotlin.Number)?.toDouble() ?: default

    fun boolean(id: String, default: Boolean = false): Boolean =
        values[id] as? Boolean ?: default

    fun file(id: String): WorkspaceActionUploadedFile? =
        values[id] as? WorkspaceActionUploadedFile

    operator fun contains(id: String): Boolean = values.containsKey(id)
}

/**
 * Result returned by [WorkspaceActionDescriptor.onSubmit] to display optional user feedback.
 */
data class WorkspaceActionResult(
    val success: Boolean = true,
    val message: String? = null,
    val refreshWorkspace: Boolean = true,
    val openUrl: String? = null
)

/**
 * Describes a contextual project action registered in the "Project" menu / Web UI.
 *
 * Plugins should prefer declarative [fields] + [onSubmit] over Swing/AWT dialogs so actions
 * work identically in both Desktop and headless/server Web UI modes.
 */
data class WorkspaceActionDescriptor(
    val id: String,
    val title: String,
    val icon: Icon? = null,
    val apiIcon: ApiIcon? = null,
    val isEnabled: () -> Boolean = { true },
    val onAction: (projectFs: SandboxFileSystem) -> Unit = {},
    val description: String = "",
    val submitLabel: String = "Apply",
    val confirmMessage: String? = null,
    val destructive: Boolean = false,
    val fields: List<WorkspaceActionField> = emptyList(),
    val onSubmit: ((projectFs: SandboxFileSystem, inputs: WorkspaceActionInputs) -> WorkspaceActionResult)? = null
) {
    init {
        require(id.isNotBlank()) { "WorkspaceActionDescriptor id must not be blank" }
        require(title.isNotBlank()) { "WorkspaceActionDescriptor title must not be blank" }
    }
}
