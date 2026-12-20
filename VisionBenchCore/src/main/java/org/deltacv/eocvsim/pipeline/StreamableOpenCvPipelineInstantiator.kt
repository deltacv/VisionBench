/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.eocvsim.pipeline

import com.github.serivesmejia.eocvsim.pipeline.instantiator.DefaultPipelineInstantiator
import com.github.serivesmejia.eocvsim.pipeline.instantiator.PipelineInstantiator
import org.deltacv.eocvsim.stream.ImageStreamer
import org.deltacv.eocvsim.virtualreflect.jvm.JvmVirtualReflection
import org.deltacv.visionbench.pipeline.VisionBenchPipeline
import org.firstinspires.ftc.robotcore.external.Telemetry
import org.openftc.easyopencv.OpenCvPipelineWrapper

class StreamableOpenCvPipelineInstantiator(
    val imageStreamer: ImageStreamer
) : PipelineInstantiator {

    override fun instantiate(clazz: Class<*>, telemetry: Telemetry) =
        DefaultPipelineInstantiator.instantiate(clazz, telemetry).apply {
            val wrapped = (this as? OpenCvPipelineWrapper)?.pipeline
            if (wrapped is StreamableOpenCvPipeline) {
                wrapped.streamer = imageStreamer
            }
        }

    override fun virtualReflectOf(pipeline: VisionBenchPipeline) = JvmVirtualReflection

    override fun variableTunerTarget(pipeline: VisionBenchPipeline) =
        (pipeline as? OpenCvPipelineWrapper)?.pipeline ?: pipeline

}
