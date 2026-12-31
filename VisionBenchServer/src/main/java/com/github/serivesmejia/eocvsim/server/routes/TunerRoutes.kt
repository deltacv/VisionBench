/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.server.routes

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.tuner.TunableBoolean
import com.github.serivesmejia.eocvsim.tuner.TunableField
import com.github.serivesmejia.eocvsim.tuner.TunableNumber
import com.github.serivesmejia.eocvsim.tuner.TunableString
import com.github.serivesmejia.eocvsim.tuner.TunerManager
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import io.javalin.Javalin
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named

class TunerRoutes(
    private val mapper: ObjectMapper
) : ServerRoutes, KoinComponent {

    private val tunerManager: TunerManager by inject()
    private val pipelineManager: PipelineManager by inject()
    private val onMainLoop: EventHandler by inject(named("onMainLoop"))

    override fun register(javalin: Javalin) {
        javalin.get("/api/tunables") { ctx ->
            ctx.json(buildTunablesPayload())
        }

        javalin.patch("/api/tunables/{name}") { ctx ->
            val name = ctx.pathParam("name")
            val field = tunerManager.fields.find { it.fieldName == name }
            if (field == null) {
                ctx.status(404).json(mapOf("error" to "Tunable field '$name' not found"))
                return@patch
            }

            val body = mapper.readTree(ctx.body())
            val index = body.get("index")?.asInt() ?: 0
            val rawValue = body.get("value")?.asText() ?: run {
                ctx.status(400).json(mapOf("error" to "Missing 'value'"))
                return@patch
            }

            val tunableValue = field.tunableValues.getOrNull(index)
            if (tunableValue == null) {
                ctx.status(400).json(mapOf("error" to "Invalid tunable value index $index"))
                return@patch
            }

            val parsedNumber = if (tunableValue is TunableNumber) {
                rawValue.toDoubleOrNull() ?: run {
                    ctx.status(400).json(mapOf("error" to "Invalid numeric value '$rawValue'"))
                    return@patch
                }
            } else {
                null
            }

            onMainLoop.once {
                when (tunableValue) {
                    is TunableNumber -> tunableValue.setFromGui(parsedNumber!!)
                    is TunableBoolean -> tunableValue.setFromGui(rawValue.toBoolean())
                    is TunableString -> tunableValue.setFromGui(rawValue)
                    else -> tunableValue.setAnyFromGui(rawValue)
                }
                if (pipelineManager.paused && pipelineManager.activeControlInfo == null) {
                    pipelineManager.requestSetPaused(false)
                }
            }
            ctx.json(mapOf("ok" to true, "name" to name, "index" to index))
        }
    }

    fun buildTunablesPayload(): List<Map<String, Any?>> =
        tunerManager.fields.map { field: TunableField<*> ->
            mapOf(
                "name" to field.fieldName,
                "type" to field.fieldTypeName,
                "allowMode" to field.allowMode.name,
                "values" to field.tunableValues.mapIndexed { idx, tv ->
                    mapOf(
                        "index" to idx,
                        "value" to tv.value.toString()
                    )
                }
            )
        }
}
