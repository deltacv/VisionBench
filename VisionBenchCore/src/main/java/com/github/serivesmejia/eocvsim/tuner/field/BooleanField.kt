/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.tuner.field

import com.github.serivesmejia.eocvsim.tuner.TunableBoolean
import com.github.serivesmejia.eocvsim.tuner.TunableField
import org.deltacv.eocvsim.virtualreflect.VirtualField

class BooleanField(
    instance: Any,
    reflectionField: VirtualField
) : TunableField<Boolean>(instance, reflectionField, AllowMode.TEXT) {


    private var _value: Boolean = initialFieldValue as? Boolean ?: false

    private val tunableValue by lazy { TunableBoolean(_value, { _value }, { updateBoolean(it) }) }

    override val tunableValues by lazy { listOf(tunableValue) }

    private fun updateBoolean(newValue: Boolean) {
        _value = newValue
        setPipelineFieldValue(_value)
    }

    override fun init() {
        reflectionField.set(_value)
    }

    override fun refreshPipelineObject() {
        val current = reflectionField.get() as? Boolean ?: return
        _value = current
    }

    override val value: Boolean
        get() = _value
}

