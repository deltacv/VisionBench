/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.test

import com.github.serivesmejia.eocvsim.tuner.TunerManager
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

class TunerManagerTest : StringSpec({

    class SamplePipelineTarget {
        @JvmField var threshold: Int = 42
        @JvmField var gain: Double = 1.5
        @JvmField var enabled: Boolean = true
        @JvmField val immutableValue: Int = 99
        private var secretValue: Int = 7
    }

    "TunerManager discovers mutable public fields and ignores private or final fields" {
        val tuner = TunerManager()
        val target = SamplePipelineTarget()

        tuner.addFieldsFrom(target)

        tuner.fields.map { it.fieldName } shouldContainExactlyInAnyOrder listOf("threshold", "gain", "enabled")
    }

    "TunerManager updates target field value and fires onValueChange" {
        val tuner = TunerManager()
        val target = SamplePipelineTarget()
        tuner.addFieldsFrom(target)

        @Suppress("UNCHECKED_CAST")
        val thresholdField = tuner.fields.find { it.fieldName == "threshold" }
            as? com.github.serivesmejia.eocvsim.tuner.TunableField<Int>

        thresholdField shouldNotBe null

        var changedCount = 0
        thresholdField!!.onValueChange { changedCount++ }
        thresholdField.setPipelineFieldValue(128)

        target.threshold shouldBe 128
        changedCount shouldBe 1
    }
})
