/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.test

import com.github.serivesmejia.eocvsim.pipeline.PipelineData
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.pipeline.PipelineSource
import com.github.serivesmejia.eocvsim.pipeline.compiled.PipelineCompileStatus
import com.github.serivesmejia.eocvsim.pipeline.compiled.PipelineCompiler
import com.github.serivesmejia.eocvsim.pipeline.instantiator.DefaultPipelineInstantiator
import com.github.serivesmejia.eocvsim.pipeline.util.PipelineExceptionTracker
import com.github.serivesmejia.eocvsim.util.LibraryLoader
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldNotBeBlank
import io.kotest.matchers.types.shouldBeInstanceOf
import org.deltacv.visionbench.pipeline.FrameContext
import org.firstinspires.ftc.robotcore.external.Telemetry
import org.firstinspires.ftc.robotcore.internal.opmode.EOCVSimTelemetryImpl
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.openftc.easyopencv.OpenCvPipeline
import org.openftc.easyopencv.OpenCvPipelineWrapper
import java.nio.file.Files

class PipelineTests : StringSpec({

    class NoArgsSamplePipeline : OpenCvPipeline() {
        var initialized = false
        var framesProcessed = 0

        override fun init(firstFrame: Mat) {
            initialized = true
        }

        override fun processFrame(input: Mat): Mat {
            framesProcessed++
            return input
        }
    }

    class TelemetrySamplePipeline(val telemetry: Telemetry) : OpenCvPipeline() {
        override fun processFrame(input: Mat): Mat = input
    }

    "DefaultPipelineInstantiator instantiates pipelines with no-arg or Telemetry constructors" {
        val telemetry = EOCVSimTelemetryImpl()

        val noArgWrapper = DefaultPipelineInstantiator.instantiate(NoArgsSamplePipeline::class.java, telemetry)
        noArgWrapper.shouldBeInstanceOf<OpenCvPipelineWrapper>()
        DefaultPipelineInstantiator.variableTunerTarget(noArgWrapper).shouldBeInstanceOf<NoArgsSamplePipeline>()

        val telemetryWrapper = DefaultPipelineInstantiator.instantiate(TelemetrySamplePipeline::class.java, telemetry)
        val inner = DefaultPipelineInstantiator.variableTunerTarget(telemetryWrapper)
        inner.shouldBeInstanceOf<TelemetrySamplePipeline>()
        (inner as TelemetrySamplePipeline).telemetry shouldBe telemetry
    }

    "OpenCvPipelineWrapper initializes and processes BGR Mat frames" {
        LibraryLoader.loadLibraries()

        val pipeline = NoArgsSamplePipeline()
        val wrapper = OpenCvPipelineWrapper(pipeline)

        val frame = Mat(64, 64, CvType.CV_8UC3, Scalar(10.0, 20.0, 30.0))
        try {
            val output = wrapper.process(frame, FrameContext(System.nanoTime()))
            output shouldNotBe null
            pipeline.initialized shouldBe true
            pipeline.framesProcessed shouldBe 1
        } finally {
            frame.release()
        }
    }

    "PipelineExceptionTracker groups repeated exceptions and resets on pipeline switch" {
        val tracker = PipelineExceptionTracker(PipelineManager())
        val dataA = PipelineData(PipelineSource.CLASSPATH, NoArgsSamplePipeline::class.java, false)
        val dataB = PipelineData(PipelineSource.CLASSPATH, TelemetrySamplePipeline::class.java, false)

        var totalExceptions = 0
        var newExceptions = 0
        tracker.onPipelineException { totalExceptions++ }
        tracker.onNewPipelineException { newExceptions++ }

        val err = IllegalStateException("test pipeline error")
        tracker.update(dataA, err)
        tracker.update(dataA, err)

        totalExceptions shouldBe 2
        newExceptions shouldBe 1
        tracker.exceptionsThrown.size shouldBe 1
        tracker.exceptionsThrown.values.first().count shouldBe 2

        tracker.update(dataB, null)
        tracker.exceptionsThrown.size shouldBe 0
    }

    "PipelineCompiler compiles valid Java pipeline, reports failures, and handles empty sources" {
        if (PipelineCompiler.IS_USABLE) {
            val tempDir = Files.createTempDirectory("visionbench-compiler-test").toFile()
            try {
                val emptySrc = tempDir.resolve("empty").apply { mkdirs() }
                val outJar = tempDir.resolve("out.jar")
                PipelineCompiler(emptySrc).compile(outJar).status shouldBe PipelineCompileStatus.NO_SOURCE

                val validSrc = tempDir.resolve("valid").apply { mkdirs() }
                validSrc.resolve("TempPipeline.java").writeText(
                    """
                    import org.opencv.core.Mat;
                    import org.openftc.easyopencv.OpenCvPipeline;

                    public class TempPipeline extends OpenCvPipeline {
                        @Override
                        public Mat processFrame(Mat input) {
                            return input;
                        }
                    }
                    """.trimIndent()
                )
                val successResult = PipelineCompiler(validSrc).compile(outJar)
                successResult.status shouldBe PipelineCompileStatus.SUCCESS
                outJar.exists() shouldBe true

                val invalidSrc = tempDir.resolve("invalid").apply { mkdirs() }
                invalidSrc.resolve("BrokenPipeline.java").writeText(
                    """
                    public class BrokenPipeline {
                        public void broken( { }
                    }
                    """.trimIndent()
                )
                val failedResult = PipelineCompiler(invalidSrc).compile(tempDir.resolve("broken.jar"))
                failedResult.status shouldBe PipelineCompileStatus.FAILED
                failedResult.message.shouldNotBeBlank()
            } finally {
                tempDir.deleteRecursively()
            }
        }
    }
})
