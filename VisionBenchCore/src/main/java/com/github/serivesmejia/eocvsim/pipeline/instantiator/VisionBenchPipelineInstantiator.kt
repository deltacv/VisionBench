/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.pipeline.instantiator

import org.deltacv.eocvsim.virtualreflect.jvm.JvmVirtualReflection
import org.deltacv.visionbench.pipeline.VisionBenchPipeline
import org.firstinspires.ftc.robotcore.external.Telemetry

object VisionBenchPipelineInstantiator : PipelineInstantiator {

    override fun instantiate(clazz: Class<*>, telemetry: Telemetry): VisionBenchPipeline {
        val constructor = clazz.getConstructor()
        return constructor.newInstance() as VisionBenchPipeline
    }

    override fun virtualReflectOf(pipeline: VisionBenchPipeline) = JvmVirtualReflection

    override fun variableTunerTarget(pipeline: VisionBenchPipeline): Any? = pipeline

}
