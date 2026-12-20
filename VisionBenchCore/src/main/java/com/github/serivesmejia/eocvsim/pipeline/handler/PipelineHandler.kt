/*
 * Copyright (c) 2023 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.pipeline.handler

import com.github.serivesmejia.eocvsim.input.InputSource
import org.deltacv.visionbench.pipeline.VisionBenchPipeline
import org.firstinspires.ftc.robotcore.external.Telemetry

interface PipelineHandler {

    fun preInit()

    fun init()

    fun processFrame(currentInputSource: InputSource?)

    fun onException()

    fun onChange(beforePipeline: VisionBenchPipeline?, newPipeline: VisionBenchPipeline, telemetry: Telemetry)

}
