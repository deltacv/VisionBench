/*
 * Copyright (c) 2021 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.pipeline

import com.github.serivesmejia.eocvsim.EOCVSim
import com.github.serivesmejia.eocvsim.config.ConfigManager
import com.github.serivesmejia.eocvsim.input.InputSourceManager
import com.github.serivesmejia.eocvsim.pipeline.compiled.CompiledPipelineManager
import com.github.serivesmejia.eocvsim.pipeline.handler.PipelineHandler
import com.github.serivesmejia.eocvsim.pipeline.instantiator.DefaultPipelineInstantiator
import com.github.serivesmejia.eocvsim.pipeline.instantiator.PipelineInstantiator
import com.github.serivesmejia.eocvsim.pipeline.instantiator.VisionBenchPipelineInstantiator
import com.github.serivesmejia.eocvsim.pipeline.instantiator.processor.ProcessorInstantiator
import com.github.serivesmejia.eocvsim.pipeline.util.PipelineExceptionTracker
import com.github.serivesmejia.eocvsim.pipeline.util.PipelineSnapshot
import com.github.serivesmejia.eocvsim.tuner.TunableFieldRegistry
import com.github.serivesmejia.eocvsim.util.InitClasspathScan
import com.github.serivesmejia.eocvsim.util.ReflectUtil
import com.github.serivesmejia.eocvsim.util.StrUtil
import com.github.serivesmejia.eocvsim.util.SysUtil
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.util.event.ParamEventHandler
import com.github.serivesmejia.eocvsim.util.orchestration.initDependency
import com.github.serivesmejia.eocvsim.util.orchestration.runDependency
import com.github.serivesmejia.eocvsim.util.orchestration.OrchestrableSubsystemBase
import com.github.serivesmejia.eocvsim.util.fps.FpsCounter
import org.deltacv.common.image.MatPoster
import org.deltacv.common.pipeline.PipelineStatisticsCalculator
import org.deltacv.common.util.loggerForThis
import org.deltacv.eocvsim.plugin.api.PipelineManagerApi
import org.deltacv.eocvsim.virtualreflect.VirtualField
import org.deltacv.eocvsim.virtualreflect.VirtualReflection
import org.deltacv.eocvsim.virtualreflect.jvm.JvmVirtualReflection
import kotlinx.coroutines.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import org.firstinspires.ftc.robotcore.external.Telemetry
import org.firstinspires.ftc.robotcore.internal.opmode.EOCVSimTelemetryImpl
import org.firstinspires.ftc.vision.VisionProcessor
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import org.deltacv.visionbench.pipeline.FrameContext
import org.deltacv.visionbench.pipeline.VisionBenchPipeline
import org.opencv.core.Mat
import org.openftc.easyopencv.OpenCvPipeline
import org.openftc.easyopencv.OpenCvPipelineWrapper
import org.openftc.easyopencv.OpenCvViewport
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.roundToLong

@OptIn(DelicateCoroutinesApi::class)
class PipelineManager : OrchestrableSubsystemBase(), KoinComponent {

    private val params: EOCVSim.Parameters by inject()

    private val classpathScan: InitClasspathScan by inject()

    private val configManager: ConfigManager by inject()
    private val inputSourceManager: InputSourceManager by inject()
    val pipelineStatisticsCalculator: PipelineStatisticsCalculator by inject()

    private val onMainUpdate: EventHandler by inject(named("onMainLoop"))
    private val scope: CoroutineScope by inject()

    val compiledPipelineManager: CompiledPipelineManager by inject()

    init {
        initDependency<InitClasspathScan>()
        initDependency<CompiledPipelineManager>()
        runDependency<InputSourceManager>()
    }

    companion object {
        var staticSnapshot: PipelineSnapshot? = null
            private set
    }

    @JvmField
    val onPipelineListRefresh = EventHandler("OnPipelineListRefresh")

    @JvmField
    val onExternalSwitchingEnable = EventHandler("OnEnableExternalPipelineSwitching")

    @JvmField
    val onExternalSwitchingDisable = EventHandler("OnDisableExternalPipelineSwitching")

    @JvmField
    val onUpdate = EventHandler("OnPipelineUpdate")

    @JvmField
    val onPipelineChange = EventHandler("OnPipelineChange")

    @JvmField
    val onPipelineTimeout = EventHandler("OnPipelineTimeout")

    @JvmField
    val onPause = EventHandler("OnPipelinePause")

    @JvmField
    val onResume = EventHandler("OnPipelineResume")

    @JvmField
    val onPipelineException = EventHandler("OnPipelineException")

    @JvmField
    val onPipelineControlChange = EventHandler("OnPipelineControlChange")

    @Volatile
    var latestPipelineException: PipelineManagerApi.PipelineExceptionInfo? = null
        private set

    private data class ControlLease(
        val ownerNamespace: String,
        val ownerLabel: String,
        val reason: String,
        val ttlMs: Long,
        val token: String,
        val suppressOutputPrompts: Boolean,
        @Volatile var lastRenewedMs: Long,
        val onReleaseRequested: (() -> Unit)?,
        val exceptionListeners: CopyOnWriteArrayList<(PipelineManagerApi.PipelineExceptionInfo) -> Unit> = CopyOnWriteArrayList(),
        val timeoutListeners: CopyOnWriteArrayList<() -> Unit> = CopyOnWriteArrayList(),
        val changeListeners: CopyOnWriteArrayList<() -> Unit> = CopyOnWriteArrayList(),
        val pauseListeners: CopyOnWriteArrayList<() -> Unit> = CopyOnWriteArrayList(),
        val resumeListeners: CopyOnWriteArrayList<() -> Unit> = CopyOnWriteArrayList(),
        val controlLostListeners: CopyOnWriteArrayList<() -> Unit> = CopyOnWriteArrayList()
    ) {
        fun clearAllListeners() {
            exceptionListeners.clear()
            timeoutListeners.clear()
            changeListeners.clear()
            pauseListeners.clear()
            resumeListeners.clear()
            controlLostListeners.clear()
        }
    }

    private val controlLock = Any()

    @Volatile
    private var activeControlLease: ControlLease? = null

    val activeControlInfo: PipelineManagerApi.PipelineControlInfo?
        get() {
            checkControlWatchdog()
            return activeControlLease?.let {
                PipelineManagerApi.PipelineControlInfo(
                    ownerNamespace = it.ownerNamespace,
                    ownerLabel = it.ownerLabel,
                    reason = it.reason,
                    ttlMs = it.ttlMs,
                    expiresAtMs = it.lastRenewedMs + it.ttlMs,
                    canRelease = it.onReleaseRequested != null
                )
            }
        }

    fun checkControlWatchdog() {
        val expired: ControlLease? = synchronized(controlLock) {
            val lease = activeControlLease ?: return@synchronized null
            if (System.currentTimeMillis() - lease.lastRenewedMs > lease.ttlMs) {
                activeControlLease = null
                lease
            } else {
                null
            }
        }
        if (expired != null) {
            logger.warn(
                "Pipeline control lease for '{}' ({}) expired after {}ms watchdog timeout",
                expired.ownerLabel,
                expired.ownerNamespace,
                expired.ttlMs
            )
            expired.controlLostListeners.forEach { cb -> runCatching { cb() } }
            expired.clearAllListeners()
            onPipelineControlChange.run()
        }
    }

    fun acquireControl(
        ownerNamespace: String,
        ownerLabel: String,
        reason: String,
        ttlMs: Long = 5000L,
        suppressOutputPrompts: Boolean = true,
        onReleaseRequested: (() -> Unit)? = null
    ): PipelineManagerApi.PipelineControlHandle {
        val effectiveTtl = ttlMs.coerceAtLeast(500L)
        val token = java.util.UUID.randomUUID().toString()
        val lease = ControlLease(
            ownerNamespace = ownerNamespace,
            ownerLabel = ownerLabel,
            reason = reason,
            ttlMs = effectiveTtl,
            token = token,
            suppressOutputPrompts = suppressOutputPrompts,
            lastRenewedMs = System.currentTimeMillis(),
            onReleaseRequested = onReleaseRequested
        )
        val preempted: ControlLease? = synchronized(controlLock) {
            val prev = activeControlLease
            activeControlLease = lease
            if (prev != null && prev.ownerNamespace != ownerNamespace) prev else null
        }
        if (preempted != null) {
            preempted.onReleaseRequested?.let { cb -> runCatching { cb() } }
            preempted.controlLostListeners.forEach { cb -> runCatching { cb() } }
            preempted.clearAllListeners()
        }
        onPipelineControlChange.run()

        return object : PipelineManagerApi.PipelineControlHandle {
            override val isActive: Boolean
                get() {
                    checkControlWatchdog()
                    return activeControlLease?.token == token
                }

            override fun renew() {
                synchronized(controlLock) {
                    val current = activeControlLease
                    if (current != null && current.token == token) {
                        current.lastRenewedMs = System.currentTimeMillis()
                    }
                }
            }

            override fun release() {
                val released = synchronized(controlLock) {
                    if (activeControlLease?.token == token) {
                        activeControlLease = null
                        true
                    } else {
                        false
                    }
                }
                if (released) {
                    lease.clearAllListeners()
                    onPipelineControlChange.run()
                }
            }

            override fun onPipelineException(listener: (PipelineManagerApi.PipelineExceptionInfo) -> Unit) {
                if (isActive) lease.exceptionListeners.add(listener)
            }

            override fun onPipelineTimeout(listener: () -> Unit) {
                if (isActive) lease.timeoutListeners.add(listener)
            }

            override fun onPipelineChange(listener: () -> Unit) {
                if (isActive) lease.changeListeners.add(listener)
            }

            override fun onPipelinePause(listener: () -> Unit) {
                if (isActive) lease.pauseListeners.add(listener)
            }

            override fun onPipelineResume(listener: () -> Unit) {
                if (isActive) lease.resumeListeners.add(listener)
            }

            override fun onControlLost(listener: () -> Unit) {
                if (isActive) lease.controlLostListeners.add(listener)
            }
        }
    }

    fun releaseControl(invokeCallback: Boolean = true): Boolean {
        val lease = synchronized(controlLock) {
            val current = activeControlLease ?: return false
            activeControlLease = null
            current
        }
        onPipelineControlChange.run()
        if (invokeCallback) {
            lease.onReleaseRequested?.let { cb ->
                runCatching { cb.invoke() }.onFailure {
                    logger.warn("Error in pipeline control onReleaseRequested callback", it)
                }
            }
        }
        lease.clearAllListeners()
        return true
    }

    val onPipelineOutputRequested = EventHandler("OnPipelineOutputRequested")
    val onPipelineIndexSelected = EventHandler("OnPipelineIndexSelected")
    val onFrameExport = ParamEventHandler<Map<String, FrameContext.ExportedValue>>("OnFrameExport")

    val logger by loggerForThis()

    val pipelineOutputPosters = java.util.concurrent.CopyOnWriteArrayList<MatPoster>()
    val pipelineFpsCounter = FpsCounter()

    var hasInitCurrentPipeline = false
        private set
    var lastPipelineAction = "processFrame"
        private set

    val pipelines = CopyOnWriteArrayList<PipelineData>()

    @Volatile
    var currentPipeline: VisionBenchPipeline? = null
        private set

    val currentUnwrappedPipeline: Any?
        get() = (currentPipeline as? OpenCvPipelineWrapper)?.pipeline ?: currentPipeline

    @Volatile
    var currentPipelineData: PipelineData? = null
        private set
    var currentPipelineName = ""
        private set
    var currentPipelineIndex = -1
        private set
    var previousPipelineIndex = 0

    var virtualReflect: VirtualReflection = JvmVirtualReflection

    var reflectTarget: Any? = null
        private set

    @Volatile
    var previousPipeline: VisionBenchPipeline? = null
        private set

    val activePipelineContexts = java.util.concurrent.CopyOnWriteArrayList<ExecutorCoroutineDispatcher>()
    private var currentPipelineContext: ExecutorCoroutineDispatcher? = null

    @Volatile
    var currentTelemetry: Telemetry? = null
        private set

    @Volatile
    var paused = false
        private set
        get() {
            if (!field) pauseReason = PauseReason.NOT_PAUSED
            return field
        }

    var pauseOnImages = true

    var pauseReason = PauseReason.NOT_PAUSED
        private set
        get() {
            if (!paused) field = PauseReason.NOT_PAUSED
            return field
        }

    var latestSnapshot: PipelineSnapshot? = null
        private set

    var lastInitialSnapshot: PipelineSnapshot? = null
        private set

    var applyLatestSnapshotOnChange = false

    val snapshotFieldFilter: (VirtualField) -> Boolean = {
        // only snapshot fields managed by the variable tuner
        // when getTunableFieldOf returns null, it means that
        // it wasn't able to find a suitable TunableField for
        // the passed Field type.
        TunableFieldRegistry.hasTunableFieldFor(it.type)
    }

    private val pipelineHandlers = mutableListOf<PipelineHandler>()
    private val pipelineInstantiators = mutableMapOf<Class<*>, PipelineInstantiator>()
    private val pipelineActions = ConcurrentHashMap<Class<*>, PipelineManagerApi.PipelineActionDescriptor>()

    //counting and tracking exceptions for logging and reporting purposes
    val pipelineExceptionTracker = PipelineExceptionTracker(this)

    private var openedPipelineOutputCount = 0

    enum class PauseReason {
        USER_REQUESTED, IMAGE_ONE_ANALYSIS, NOT_PAUSED
    }

    override suspend fun init() {
        logger.info("Initializing...")

        pipelineStatisticsCalculator.init()
        onPipelineChange.attach {
            pipelineStatisticsCalculator.init()
        }

        //add default pipeline
        addPipelineClass(DefaultPipeline::class.java)

        //scan for pipelines
        for (pipelineClass in classpathScan.scanResult!!.pipelineClasses) {
            addPipelineClass(pipelineClass)
        }

        logger.info("Found " + pipelines.size + " pipeline(s)")

        // add instantiator for VisionBenchPipeline (first-class, BGR native)
        addInstantiator(VisionBenchPipeline::class.java, VisionBenchPipelineInstantiator)
        // add instantiator for OpenCvPipeline (wrapped in OpenCvPipelineWrapper)
        addInstantiator(OpenCvPipeline::class.java, DefaultPipelineInstantiator)
        // add instantiator for VisionProcessor (wraps a VisionProcessor around an OpenCvPipeline)
        addInstantiator(VisionProcessor::class.java, ProcessorInstantiator)

        // changing to initial pipeline
        onUpdate.once {
            if (compiledPipelineManager.isBuildRunning && staticSnapshot != null)
                compiledPipelineManager.onBuildEnd.once {
                    applyStaticSnapOrDef()
                }
            else
                applyStaticSnapOrDef()
        }

        pipelineExceptionTracker.onNewPipelineException {
            val telemetry = currentTelemetry
            val suppressPrompts = activeControlInfo != null && activeControlLease?.suppressOutputPrompts == true

            if (!suppressPrompts && openedPipelineOutputCount <= 3) {
                onPipelineOutputRequested.run()
                openedPipelineOutputCount++
            }

            if (telemetry is EOCVSimTelemetryImpl) {
                telemetry.errItem.caption = "[/!\\]"
                telemetry.errItem.setValue("Uncaught exception thrown, check Workspace -> Output.")
                telemetry.forceTelemetryTransmission()
            }
        }

        pipelineExceptionTracker.onPipelineExceptionClear {
            val telemetry = currentTelemetry

            if (telemetry is EOCVSimTelemetryImpl) {
                telemetry.errItem.caption = ""
                telemetry.errItem.setValue("")
                telemetry.forceTelemetryTransmission()
            }
        }

        onUpdate {
            if (currentPipeline != null) {
                for (pipelineHandler in pipelineHandlers) {
                    pipelineHandler.processFrame(inputSourceManager.currentInputSource)
                }
            }
        }

        onPipelineChange {
            openedPipelineOutputCount = 0

            if (currentPipeline != null) {
                for (pipelineHandler in pipelineHandlers) {
                    pipelineHandler.onChange(previousPipeline, currentPipeline!!, currentTelemetry!!)
                }
            }

            if (activeControlInfo != null) {
                activeControlLease?.changeListeners?.forEach { cb -> runCatching { cb() } }
            }
        }

        onPipelineTimeout {
            if (activeControlInfo != null) {
                activeControlLease?.timeoutListeners?.forEach { cb -> runCatching { cb() } }
            }
        }

        onPause {
            if (activeControlInfo != null) {
                activeControlLease?.pauseListeners?.forEach { cb -> runCatching { cb() } }
            }
        }

        onResume {
            if (activeControlInfo != null) {
                activeControlLease?.resumeListeners?.forEach { cb -> runCatching { cb() } }
            }
        }

        pipelineExceptionTracker.onPipelineException {
            if (currentPipeline != null) {
                for (pipelineHandler in pipelineHandlers) {
                    pipelineHandler.onException()
                }
            }
        }
    }

    private fun applyStaticSnapOrDef() {
        onUpdate.once {
            if (!applyStaticSnapshot()) {
                val params = this.params

                // changing to the initial pipeline, defined by the eocv sim parameters or the default pipeline
                if (params.initialPipelineName != null) {
                    changePipeline(
                        params.initialPipelineName!!,
                        params.initialPipelineSource ?: PipelineSource.CLASSPATH
                    )
                } else {
                    forceChangePipeline(0)
                }
            }

            onExternalSwitchingEnable.run() // enable external pipeline switching after initial pipeline is set
        }
    }

    private var wasBuildRunning = false
    private var pipelineInputMat: Mat? = null

    override suspend fun run() {
        checkControlWatchdog()
        val telemetry = currentTelemetry
        onUpdate.run()

        if (telemetry is EOCVSimTelemetryImpl) {
            if (compiledPipelineManager.isBuildRunning) {
                telemetry.infoItem.caption = "[>]"
                telemetry.infoItem.setValue("Building java files in workspace...")
                telemetry.forceTelemetryTransmission()
            } else {
                telemetry.infoItem.caption = ""
                telemetry.infoItem.setValue("")
            }

            if (wasBuildRunning != compiledPipelineManager.isBuildRunning) {
                telemetry.forceTelemetryTransmission()
            }

            wasBuildRunning = compiledPipelineManager.isBuildRunning
        }

        if (paused || currentPipeline == null) {
            updateExceptionTracker()
            return
        }

        lastPipelineAction = if (!hasInitCurrentPipeline) {
            "init/processFrame"
        } else {
            "processFrame"
        }

        val sourceMat = inputSourceManager.lastMatFromSource
        val inputMat = if (sourceMat != null && !sourceMat.empty()) {
            val buf = pipelineInputMat ?: Mat().also { pipelineInputMat = it }
            sourceMat.copyTo(buf)
            buf
        } else {
            null
        }

        pipelineStatisticsCalculator.newPipelineFrameStart()

        //run our pipeline in the background until it finishes or gets cancelled
        val pipelineJob = scope.launch(currentPipelineContext!!) {
            try {
                //if we have a pipeline, we run it right here, passing the input mat
                //given to us. we'll post the frame the pipeline returns as long
                //as we haven't run out of time (the main loop will not wait it
                //forever to finish its job). if we run out of time, and if the
                //pipeline ever returns, we will not post the frame, since we
                //don't know when it was actually requested, we might even be in
                //a different pipeline at this point. we also call init if we
                //haven't done so.

                //check if we're still active (not timeouted)
                //after initialization
                if (inputMat != null) {
                    if (!hasInitCurrentPipeline) {
                        for (pipeHandler in pipelineHandlers) {
                            pipeHandler.preInit()
                        }
                    }

                    pipelineStatisticsCalculator.beforeProcessFrame()

                    val frameCtx = FrameContext(
                        inputSourceManager.currentInputSource?.captureTimeNanos ?: System.nanoTime()
                    )
                    val pipelineResult = currentPipeline?.processInternal(inputMat, frameCtx)

                    pipelineStatisticsCalculator.afterProcessFrame()

                    if (isActive) {
                        val exported = frameCtx.exportedValues
                        if (!exported.isNullOrEmpty()) {
                            onFrameExport.run(exported)
                        }
                    }

                    pipelineResult?.let { outputMat ->
                        if (isActive) {
                            pipelineFpsCounter.update()

                            if (pipelineOutputPosters.isNotEmpty()) {
                                val frameContext = OpenCvViewport.FrameContext(
                                    frameCtx.overlayActions,
                                    currentPipeline !is OpenCvPipelineWrapper
                                )
                                for (poster in pipelineOutputPosters) {
                                    try {
                                        poster.post(outputMat, frameContext)
                                    } catch (ex: Exception) {
                                        logger.error(
                                            "Uncaught exception thrown while posting pipeline output Mat to poster",
                                            ex
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (!hasInitCurrentPipeline) {
                        for (pipeHandler in pipelineHandlers) {
                            pipeHandler.init()
                        }

                        logger.info("Initialized pipeline $currentPipelineName")

                        hasInitCurrentPipeline = true
                    }
                }

                updateExceptionTracker()
            } catch (ex: Exception) { //handling exceptions from pipelines
                if (!hasInitCurrentPipeline) {
                    notifyPipelineException(
                        currentPipelineData,
                        ex,
                        PipelineManagerApi.PipelineExceptionPhase.INIT
                    )
                    pipelineExceptionTracker.addMessage("Error while initializing requested pipeline, \"$currentPipelineName\". Falling back to default.")
                    pipelineExceptionTracker.addMessage(
                        StrUtil.fromException(ex).trim()
                    )

                    logger.error(
                        "Error while initializing requested pipeline, $currentPipelineName. Falling back to default.",
                        ex
                    )

                    if (activeControlInfo != null) {
                        requestSetPaused(true)
                    } else {
                        changePipeline(0)
                    }
                } else {
                    updateExceptionTracker(ex)
                }
            }

            pipelineStatisticsCalculator.endFrame()
        }

        val configTimeout = configManager.config.pipelineTimeout

        //allow double timeout if we haven't initialized the pipeline
        val timeout = if (hasInitCurrentPipeline) {
            configTimeout.ms
        } else {
            (configTimeout.ms * 1.8).roundToLong()
        }

        try {
            //ok! this is the part in which we'll wait for the pipeline with a timeout
            withTimeout(timeout) {
                pipelineJob.join()
            }
        } catch (_: TimeoutCancellationException) {
            // Drop reference to pipelineInputMat so the still-running timed-out job cannot race with the next frame
            pipelineInputMat = null
            if (activeControlInfo != null) {
                requestSetPaused(true)
            } else {
                //oops, pipeline ran out of time! we'll fall back
                //to default pipeline to avoid further issues.
                requestForceChangePipeline(0)
            }
            //also call the event listeners in case
            //someone wants to do something here
            onPipelineTimeout.run()
            if (activeControlInfo != null) {
                activeControlLease?.timeoutListeners?.forEach { cb -> runCatching { cb() } }
            }

            logger.warn("User pipeline $currentPipelineName took too long to $lastPipelineAction (more than $timeout ms), falling back to DefaultPipeline.")
        } finally {
            //we cancel our pipeline job so that it
            //doesn't post the output mat from the
            //pipeline if it ever returns.
            pipelineJob.cancel()
        }
    }

    private fun updateExceptionTracker(ex: Throwable? = null) {
        val data = currentPipelineData ?: return
        if (ex != null) {
            notifyPipelineException(data, ex, PipelineManagerApi.PipelineExceptionPhase.PROCESS_FRAME)
        }
        pipelineExceptionTracker.update(data, ex)
    }

    private fun notifyPipelineException(
        data: PipelineData?,
        ex: Throwable,
        phase: PipelineManagerApi.PipelineExceptionPhase
    ) {
        val pipelineData = data ?: return
        val apiSource = when (pipelineData.source) {
            PipelineSource.CLASSPATH -> PipelineManagerApi.PipelineSource.CLASSPATH
            PipelineSource.COMPILED_ON_RUNTIME -> PipelineManagerApi.PipelineSource.RUNTIME
            PipelineSource.ANONYMOUS -> PipelineManagerApi.PipelineSource.ANONYMOUS
            PipelineSource.PLUGIN -> PipelineManagerApi.PipelineSource.PLUGIN
        }
        val info = PipelineManagerApi.PipelineExceptionInfo(
            pipeline = PipelineManagerApi.PipelineData(apiSource, pipelineData.clazz, pipelineData.hidden),
            throwable = ex,
            message = StrUtil.fromException(ex).trim(),
            phase = phase
        )
        latestPipelineException = info
        onPipelineException.run()
        if (activeControlInfo != null) {
            activeControlLease?.exceptionListeners?.forEach { cb -> runCatching { cb(info) } }
        }
    }

    fun callViewportTapped() = currentPipeline?.let { pipeline -> //run only if our pipeline is not null
        if (pipeline !is OpenCvPipelineWrapper) return@let
        if (paused) requestSetPaused(false)

        //similar to pipeline processFrame, call the user function in the background
        //and wait for some X timeout for the user to finisih doing what it has to do.
        val viewportTappedJob = scope.launch(currentPipelineContext ?: EmptyCoroutineContext) {
            pipeline.pipeline.onViewportTapped()
        }

        val configTimeoutMs = configManager.config.pipelineTimeout.ms

        try {
            //perform the timeout here (we'll block for a bit
            //and if it runs out of time, give up and move on)
            runBlocking {
                withTimeout(configTimeoutMs) {
                    viewportTappedJob.join()
                }
            }
        } catch (_: TimeoutCancellationException) {
            //send a warning to the user
            logger.warn("User pipeline $currentPipelineName took too long to handle onViewportTapped (more than $configTimeoutMs ms).")
        } finally {
            //cancel the job
            viewportTappedJob.cancel()
        }
    }

    fun requestAddPipelineClasses(
        classes: List<Class<*>>,
        source: PipelineSource = PipelineSource.CLASSPATH,
        hidden: Boolean = false,
        refreshGui: Boolean = false
    ) {
        onUpdate.once {
            for (clazz in classes) {
                addPipelineClass(clazz, source, hidden)
            }
            if (refreshGui) onPipelineListRefresh.run()
        }
    }

    fun subscribePipelineHandler(handler: PipelineHandler) {
        pipelineHandlers.add(handler)
    }

    fun addInstantiator(instantiatorFor: Class<*>, instantiator: PipelineInstantiator) {
        logger.info("Added pipeline instantiator for ${instantiatorFor.name}/${instantiatorFor.classLoader} (${instantiator.javaClass.simpleName})")
        pipelineInstantiators[instantiatorFor] = instantiator
    }

    fun removeInstantiator(instantiatorFor: Class<*>, instantiator: PipelineInstantiator) {
        pipelineInstantiators.remove(instantiatorFor, instantiator)
    }

    fun setPipelineAction(
        pipelineClass: Class<*>,
        action: PipelineManagerApi.PipelineActionDescriptor?
    ) {
        if (action == null) {
            pipelineActions.remove(pipelineClass)
        } else {
            pipelineActions[pipelineClass] = action
        }
        if (pipelines.any { it.clazz == pipelineClass }) {
            onPipelineListRefresh.run()
        }
    }

    fun getPipelineAction(pipelineClass: Class<*>): PipelineManagerApi.PipelineActionDescriptor? =
        pipelineActions[pipelineClass]

    fun removePipelineAction(pipelineClass: Class<*>) {
        pipelineActions.remove(pipelineClass)
    }

    fun getInstantiatorFor(clazz: Class<*>): PipelineInstantiator? {
        var possibleInstantiator: PipelineInstantiator? = null

        logger.debug("Searching instantiator for pipeline class {}, loader {}", clazz.name, clazz.classLoader)

        for ((instantiatorFor, instantiator) in pipelineInstantiators) {
            logger.debug(
                " - Checking against instantiator for {} loaded by {}",
                instantiatorFor.name,
                instantiatorFor.classLoader
            )

            if (!instantiator.isUsable) continue // discard unusable instantiators

            if (clazz == instantiatorFor) {
                possibleInstantiator = instantiator
                break
            } else if (ReflectUtil.hasSuperclass(clazz, instantiatorFor)) {
                possibleInstantiator = instantiator
            }
        }

        return possibleInstantiator
    }

    @Suppress("UNCHECKED_CAST")
    @JvmOverloads
    fun addPipelineClass(
        c: Class<*>,
        source: PipelineSource = PipelineSource.CLASSPATH,
        hidden: Boolean = false
    ): Int? {
        try {
            pipelines.add(PipelineData(source, c, hidden))
            return pipelines.size - 1
        } catch (ex: Exception) {
            logger.warn("Error while adding pipeline class", ex)
            updateExceptionTracker(ex)
        }
        return null
    }

    @JvmOverloads
    fun removeAllPipelinesFrom(
        source: PipelineSource,
        refreshGuiPipelineList: Boolean = true,
        changeToDefaultIfRemoved: Boolean = true
    ) {
        for (pipeline in pipelines.toTypedArray()) {
            if (pipeline.source == source) {
                pipelines.remove(pipeline)

                if (currentPipeline != null && (reflectTarget?.javaClass == pipeline.clazz || currentPipeline!!::class.java == pipeline.clazz)) {
                    if (changeToDefaultIfRemoved)
                        requestChangePipeline(0) //change to default pipeline if the current pipeline was deleted
                }
            }
        }

        if (refreshGuiPipelineList) onPipelineListRefresh.run()
    }

    @JvmOverloads
    fun requestRemoveAllPipelinesFrom(
        source: PipelineSource,
        refreshGuiPipelineList: Boolean = true,
        changeToDefaultIfRemoved: Boolean = true
    ) {
        onUpdate.once {
            removeAllPipelinesFrom(source, refreshGuiPipelineList, changeToDefaultIfRemoved)
        }
    }

    fun changePipeline(name: String, source: PipelineSource) {
        for ((i, data) in pipelines.withIndex()) {
            if (data.clazz.simpleName.equals(name, true) && data.source == source) {
                changePipeline(i)
                return
            }

            if (data.clazz.name.equals(name, true) && data.source == source) {
                changePipeline(i)
                return
            }
        }

        logger.warn("Pipeline class with name $name and source $source couldn't be found")
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun forceChangePipeline(
        clazz: Class<*>,
        applyLatestSnapshot: Boolean,
        applyStaticSnapshot: Boolean
    ) {
        captureSnapshot()

        logger.info("loadPipeline -> ${clazz.name}")
        SysUtil.debugLogCalled("loadPipeline")

        val instantiator = getInstantiatorFor(clazz)
            ?: throw NoSuchMethodException("No instantiator for ${clazz.name}")

        val nextTelemetry = EOCVSimTelemetryImpl()
        val nextPipeline = instantiator.instantiate(clazz, nextTelemetry)

        previousPipelineIndex = currentPipelineIndex
        previousPipeline = currentPipeline

        hasInitCurrentPipeline = false
        currentPipeline = nextPipeline
        currentTelemetry = nextTelemetry
        currentPipelineName = clazz.simpleName

        virtualReflect = instantiator.virtualReflectOf(currentPipeline!!)
        reflectTarget = instantiator.variableTunerTarget(currentPipeline!!)

        currentTelemetry?.update()

        val snap = PipelineSnapshot(
            virtualReflect.contextOf(reflectTarget!!)!!,
            snapshotFieldFilter
        )

        lastInitialSnapshot = if (applyLatestSnapshot) {
            applyLatestSnapshot()
            snap
        } else snap

        if (applyStaticSnapshot) staticSnapshot?.transferTo(reflectTarget!!)

        currentPipelineContext?.let { prev ->
            activePipelineContexts.remove(prev)
            prev.close()
        }
        currentPipelineContext = newSingleThreadContext("Pipeline-$currentPipelineName")
        activePipelineContexts.add(currentPipelineContext!!)

        setPaused(false)

        if (configManager.config.pauseOnImages && pauseOnImages && activeControlInfo == null) {
            inputSourceManager.pauseIfImageTwoFrames()
        }

        onPipelineChange.run()
    }

    /**
     * Changes to the requested pipeline, no matter
     * if we're currently on the same pipeline or not
     *
     * This version receives a Class instead of an index
     * which allows running a pipeline without needing
     * to register it first.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun forceChangePipelineAnonymous(
        clazz: Class<*>,
        applyLatestSnapshot: Boolean = applyLatestSnapshotOnChange,
        applyStaticSnapshot: Boolean = false
    ) {
        currentPipelineIndex = -1
        currentPipelineData = PipelineData(PipelineSource.ANONYMOUS, clazz, hidden = true)

        forceChangePipeline(clazz, applyLatestSnapshot, applyStaticSnapshot)
    }

    /**
     * Changes to the requested pipeline, no matter
     * if we're currently on the same pipeline or not
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun forceChangePipeline(
        index: Int?,
        applyLatestSnapshot: Boolean = applyLatestSnapshotOnChange,
        applyStaticSnapshot: Boolean = false
    ) {
        if (index == null) {
            previousPipelineIndex = currentPipelineIndex
            currentPipeline = null
            currentPipelineData = null
            currentPipelineIndex = -1
            currentPipelineName = ""
            currentPipelineContext?.let { prev ->
                activePipelineContexts.remove(prev)
                prev.close()
            }
            currentPipelineContext = null
            onPipelineChange.run()
            return
        }

        val data = pipelines[index]

        currentPipelineIndex = index
        currentPipelineData = data

        forceChangePipeline(
            clazz = data.clazz,
            applyLatestSnapshot = applyLatestSnapshot,
            applyStaticSnapshot = applyStaticSnapshot
        )

        onPipelineIndexSelected.run()
    }

    /**
     * Change to the requested pipeline only if we're
     * not in the requested pipeline right now.
     */
    fun changePipelineAnonymous(clazz: Class<*>) {
        val ctrl = activeControlInfo
        if (ctrl != null) {
            logger.warn("Ignoring changePipelineAnonymous(${clazz.name}) while pipeline is controlled by ${ctrl.ownerLabel} (${ctrl.ownerNamespace})")
            return
        }
        if (currentPipeline != null && currentPipeline!!::class.java == clazz) return

        forceChangePipelineAnonymous(clazz)
    }

    /**
     * Change to the requested pipeline only if we're
     * not in the requested pipeline right now.
     */
    fun changePipeline(index: Int?) {
        val ctrl = activeControlInfo
        if (ctrl != null) {
            logger.warn("Ignoring changePipeline($index) while pipeline is controlled by ${ctrl.ownerLabel} (${ctrl.ownerNamespace})")
            return
        }
        if (index == currentPipelineIndex) return
        forceChangePipeline(index)
    }

    fun requestChangePipeline(index: Int?) {
        onUpdate.once {
            changePipeline(index)
        }
    }

    fun requestForceChangePipeline(index: Int) {
        SysUtil.debugLogCalled("requestForceChangePipeline")

        onUpdate.once { forceChangePipeline(index) }
    }

    fun applyLatestSnapshot() {
        if (reflectTarget != null && latestSnapshot != null) {
            latestSnapshot!!.transferTo(reflectTarget!!, lastInitialSnapshot)
        }
    }

    fun captureSnapshot() {
        if (currentPipeline != null) {
            latestSnapshot = PipelineSnapshot(virtualReflect.contextOf(reflectTarget!!)!!, snapshotFieldFilter)
        }
    }

    fun captureStaticSnapshot() {
        if (currentPipeline != null) {
            staticSnapshot = PipelineSnapshot(virtualReflect.contextOf(reflectTarget!!)!!, snapshotFieldFilter)
        }
    }

    fun applyStaticSnapshot(): Boolean {
        staticSnapshot?.let { snap ->
            onUpdate.once {
                val index = getIndexOf(snap.pipelineClass)

                if (index != null) {
                    forceChangePipeline(index, applyStaticSnapshot = true)
                    staticSnapshot = null
                }
            }
            return@applyStaticSnapshot true
        }

        staticSnapshot = null
        return false
    }

    fun getIndexOf(pipelineClass: Class<*>, source: PipelineSource = PipelineSource.CLASSPATH): Int? {
        for ((i, pipelineData) in pipelines.withIndex()) {
            if (pipelineData.clazz.name == pipelineClass.name && pipelineData.source == source) {
                return i
            }
        }

        return null
    }

    fun getPipelinesFrom(source: PipelineSource): Array<PipelineData> {
        val pipelinesData = arrayListOf<PipelineData>()

        for (pipeline in pipelines) {
            if (pipeline.source == source)
                pipelinesData.add(pipeline)
        }

        return pipelinesData.toTypedArray()
    }

    fun setPaused(paused: Boolean, pauseReason: PauseReason = PauseReason.USER_REQUESTED) {
        if (paused && pauseReason == PauseReason.IMAGE_ONE_ANALYSIS && activeControlInfo != null) {
            return
        }
        this.paused = paused

        logger.info("${if (paused) "Paused" else "Resumed"} pipeline execution (reason: $pauseReason)")

        if (this.paused) {
            this.pauseReason = pauseReason
            onPause.run()
        } else {
            this.pauseReason = PauseReason.NOT_PAUSED
            onResume.run()
        }
    }

    @JvmOverloads
    fun requestSetPaused(paused: Boolean, pauseReason: PauseReason = PauseReason.USER_REQUESTED) {
        onMainUpdate.once { setPaused(paused, pauseReason) }

    }

    fun reloadPipelineByName() {
        if (activeControlInfo != null) {
            return
        }
        for ((i, pipeline) in pipelines.withIndex()) {
            if (pipeline.clazz.name == currentPipelineData?.clazz?.name && pipeline.source == currentPipelineData?.source) {
                forceChangePipeline(i, true)
                return
            }
        }

        forceChangePipeline(0) // default pipeline
    }

}

enum class PipelineTimeout(val ms: Long, val coolName: String) {
    LOW(1000, "Low (1 sec)"),
    MEDIUM(4100, "Medium (4.1 secs)"),
    HIGH(8200, "High (8.2 secs)"),
    HIGHEST(12400, "Highest (12.4 secs)");

    companion object {
        @JvmStatic
        fun fromCoolName(coolName: String): PipelineTimeout? {
            for (timeout in entries) {
                if (timeout.coolName == coolName)
                    return timeout
            }
            return null
        }
    }
}

enum class PipelineFps(val fps: Int, val coolName: String) {
    LOW(10, "Low (10 FPS)"),
    MEDIUM(30, "Medium (30 FPS)"),
    HIGH(60, "High (60 FPS)"),
    HIGHEST(100, "Highest (100 FPS)"),
    UNLIMITED_POWER(Int.MAX_VALUE, "Unlimited Power! (no FPS cap)");

    companion object {
        @JvmStatic
        fun fromCoolName(coolName: String): PipelineFps? {
            for (fps in entries) {
                if (fps.coolName == coolName)
                    return fps
            }
            return null
        }
    }
}

data class PipelineData(val source: PipelineSource, val clazz: Class<*>, val hidden: Boolean)

enum class PipelineSource { CLASSPATH, COMPILED_ON_RUNTIME, ANONYMOUS, PLUGIN }

