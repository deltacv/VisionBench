/*
 * Copyright (c) 2023 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.pipeline.instantiator

import org.deltacv.eocvsim.virtualreflect.VirtualReflection
import org.deltacv.visionbench.pipeline.VisionBenchPipeline
import org.firstinspires.ftc.robotcore.external.Telemetry

interface PipelineInstantiator {

    val isUsable: Boolean
        get() = true

    fun instantiate(clazz: Class<*>, telemetry: Telemetry): VisionBenchPipeline

    fun virtualReflectOf(pipeline: VisionBenchPipeline): VirtualReflection
    fun variableTunerTarget(pipeline: VisionBenchPipeline): Any?

}
