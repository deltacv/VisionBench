/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.tuner

import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.tuner.exception.CancelTunableFieldAddingException
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.util.orchestration.OrchestrableSubsystemBase
import com.github.serivesmejia.eocvsim.util.orchestration.initDependency
import com.github.serivesmejia.eocvsim.util.orchestration.runDependency
import org.deltacv.common.util.loggerForThis
import org.deltacv.eocvsim.virtualreflect.VirtualField
import org.deltacv.eocvsim.virtualreflect.VirtualReflection
import org.deltacv.eocvsim.virtualreflect.jvm.JvmVirtualReflection
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class TunerManager : OrchestrableSubsystemBase(), KoinComponent {

    private val pipelineManager: PipelineManager by inject()

    init {
        initDependency<PipelineManager>()
        runDependency<PipelineManager>()
    }

    val logger by loggerForThis()

    val fields = mutableListOf<TunableField<*>>()

    val onTunableFieldsUpdated = EventHandler("TunerManager-OnFieldsUpdated")
    val onReevaluateConfigs = EventHandler("TunerManager-OnReevaluateConfigs")

    var reflect: VirtualReflection = JvmVirtualReflection

    private var lastUpdateNanos = 0L
    private val updateIntervalNanos = 50_000_000L // 20 Hz reflection polling cap

    override suspend fun init() {
        pipelineManager.onPipelineChange.attach { reset() }
        refreshFields()
    }

    private fun refreshFields() {
        pipelineManager.reflectTarget?.let { target ->
            addFieldsFrom(target)
            onTunableFieldsUpdated.run()

            val iterator = fields.iterator()
            while (iterator.hasNext()) {
                val field = iterator.next()
                try {
                    field.init()
                } catch (e: CancelTunableFieldAddingException) {
                    logger.info("Field ${field.fieldName} was removed due to \"${e.message}\"")
                    iterator.remove()
                }
            }
        }
    }

    override suspend fun run() {
        if (fields.isEmpty()) return

        val now = System.nanoTime()
        if (now - lastUpdateNanos < updateIntervalNanos) return
        lastUpdateNanos = now

        for (i in fields.indices) {
            val field = fields.getOrNull(i) ?: continue
            try {
                field.update()
            } catch (ex: Exception) {
                logger.error("Error while updating field ${field.fieldName}", ex)
            }
        }
    }

    override suspend fun destroy() {
        reset()
    }

    fun reset() {
        fields.clear()
        refreshFields()
    }

    fun newTunableFieldInstanceFor(field: VirtualField, pipeline: Any): TunableField<*>? {
        return TunableFieldRegistry.getTunableFieldFor(field, pipeline)
    }

    fun addFieldsFrom(pipeline: Any) {
        val reflectContext = reflect.contextOf(pipeline) ?: return
        val virtualFields = reflectContext.fields

        for (field in virtualFields) {
            val tunableField = newTunableFieldInstanceFor(field, pipeline)
            if (tunableField != null) {
                fields.add(tunableField)
            }
        }
    }

    fun getCurrentTunableFieldWithLabel(label: String): TunableField<*>? {
        val labeledField = fields.find { it.reflectionField.label == label }
        labeledField?.isIgnoreGuiUpdates = true
        return labeledField
    }

    fun reevaluateConfigs() {
        onReevaluateConfigs.run()
    }

}
