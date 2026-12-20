/*
 * Copyright (c) 2023 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.pipeline.handler

import org.deltacv.visionbench.pipeline.VisionBenchPipeline
import org.firstinspires.ftc.robotcore.external.Telemetry
import org.openftc.easyopencv.OpenCvPipeline
import org.openftc.easyopencv.OpenCvPipelineWrapper

abstract class SpecificPipelineHandler<P: OpenCvPipeline>(
    val typeChecker: (OpenCvPipeline) -> Boolean
) : PipelineHandler {

    var pipeline: P? = null
        private set

    var telemetry: Telemetry? = null
        private set

    @Suppress("UNCHECKED_CAST")
    override fun onChange(beforePipeline: VisionBenchPipeline?, newPipeline: VisionBenchPipeline, telemetry: Telemetry) {
        val unwrapped = (newPipeline as? OpenCvPipelineWrapper)?.pipeline
        if (unwrapped != null && typeChecker(unwrapped)) {
            this.pipeline = unwrapped as P
            this.telemetry = telemetry
        } else {
            this.pipeline = null
            this.telemetry = null // "don't get paid enough to handle this shit"
                                  // - OpModePipelineHandler, probably
        }
    }

}
