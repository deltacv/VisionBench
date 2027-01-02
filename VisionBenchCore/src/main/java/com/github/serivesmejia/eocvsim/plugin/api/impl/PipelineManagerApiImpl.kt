/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.plugin.api.impl

import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.pipeline.instantiator.PipelineInstantiator
import org.deltacv.eocvsim.plugin.EOCVSimPlugin
import org.deltacv.eocvsim.plugin.api.PipelineInstantiatorApi
import org.deltacv.eocvsim.plugin.api.PipelineManagerApi
import org.deltacv.eocvsim.plugin.api.PipelineManagerApi.PipelineSource
import org.deltacv.visionbench.pipeline.VisionBenchPipeline
import org.firstinspires.ftc.robotcore.external.Telemetry
import org.openftc.easyopencv.OpenCvPipelineWrapper
import java.util.concurrent.CopyOnWriteArrayList

private class EOCVSimPipelineInstantiatorApiDelegate(val instantiator: PipelineInstantiatorApi) : PipelineInstantiator {
    override val isUsable get() = !instantiator.isDisabled

    override fun instantiate(
        clazz: Class<*>,
        telemetry: Telemetry
    ): VisionBenchPipeline {
        return OpenCvPipelineWrapper(instantiator.instantiatePipeline(clazz, telemetry))
    }

    override fun virtualReflectOf(pipeline: VisionBenchPipeline) = instantiator.virtualReflectionFor((pipeline as OpenCvPipelineWrapper).pipeline)

    override fun variableTunerTarget(pipeline: VisionBenchPipeline) = instantiator.variableTunerTargetFor((pipeline as OpenCvPipelineWrapper).pipeline)
}

class PipelineManagerApiImpl(owner: EOCVSimPlugin, val internalPipelineManager: PipelineManager) : PipelineManagerApi(owner) {

    private val ownedPipelines = CopyOnWriteArrayList<Pair<Class<*>, com.github.serivesmejia.eocvsim.pipeline.PipelineSource>>()
    private val ownedInstantiators = CopyOnWriteArrayList<Pair<Class<*>, PipelineInstantiator>>()
    private val ownedActionClasses = CopyOnWriteArrayList<Class<*>>()
    private val ownedControlHandles = CopyOnWriteArrayList<PipelineControlHandle>()

    private val pluginNamespace: String = runCatching {
        owner.context.loader.pluginInfo.namespace
    }.getOrElse {
        owner::class.java.packageName.ifBlank { owner::class.java.name }
    }

    private val pluginDefaultLabel: String = runCatching {
        owner.context.loader.pluginInfo.name
    }.getOrElse {
        ownerName
    }

    override val onPipelineListRefreshHook by apiField { EventHandlerHookApiImpl(owner, internalPipelineManager.onPipelineListRefresh) }

    override val onExternalSwitchingEnabledHook by apiField { EventHandlerHookApiImpl(owner, internalPipelineManager.onExternalSwitchingEnable) }
    override val onExternalSwitchingDisabledHook by apiField { EventHandlerHookApiImpl(owner, internalPipelineManager.onExternalSwitchingDisable) }

    override val onPipelineChangeHook by apiField { EventHandlerHookApiImpl(owner, internalPipelineManager.onPipelineChange) }
    override val onPipelineTimeoutHook by apiField { EventHandlerHookApiImpl(owner, internalPipelineManager.onPipelineTimeout) }
    override val onPauseHook by apiField { EventHandlerHookApiImpl(owner, internalPipelineManager.onPause) }
    override val onResumeHook by apiField { EventHandlerHookApiImpl(owner, internalPipelineManager.onResume) }
    override val onPipelineExceptionHook by apiField { EventHandlerHookApiImpl(owner, internalPipelineManager.onPipelineException) }

    override val latestPipelineException: PipelineExceptionInfo? by liveApiField {
        internalPipelineManager.latestPipelineException
    }

    override val pipelines: List<PipelineData> by liveApiField {
        internalPipelineManager.pipelines.map {
            PipelineData(it.source.mapToApi(), it.clazz, it.hidden)
        }
    }
    override val previousPipelineInstance by liveApiField { internalPipelineManager.previousPipeline }
    override val currentPipelineInstance by liveApiField { internalPipelineManager.currentPipeline }

    override val currentPipelineData by liveApiField {
        internalPipelineManager.currentPipelineData?.let {
            PipelineData(it.source.mapToApi(), it.clazz, it.hidden)
        }
    }
    override val currentPipelineName by liveApiField { internalPipelineManager.currentPipelineName }

    override val currentPipelineIndex by liveApiField { internalPipelineManager.currentPipelineIndex }
    override val previousPipelineIndex by liveApiField { internalPipelineManager.previousPipelineIndex }

    override val virtualReflect by liveApiField { internalPipelineManager.virtualReflect }
    override val reflectTarget by liveApiField { internalPipelineManager.reflectTarget }

    override val pauseReason by liveApiField { internalPipelineManager.pauseReason.mapToApi() }

    override val isPaused by liveApiField { internalPipelineManager.paused }

    override fun pause(pauseReason: PipelinePauseReason) = apiImpl {
        internalPipelineManager.setPaused(true, pauseReason.mapToInternal())
    }
    override fun resume() = apiImpl {
        internalPipelineManager.setPaused(false, PipelineManager.PauseReason.NOT_PAUSED)
    }

    override fun addPipelineClass(
        pipeline: PipelineClass,
        source: PipelineSource,
        hidden: Boolean
    ): Int? = apiImpl {
        val internalSource = source.mapToInternal()
        val index = internalPipelineManager.addPipelineClass(pipeline, internalSource, hidden)
        if (index != null) {
            ownedPipelines.add(pipeline to internalSource)
        }
        index
    }

    override fun removePipelineAt(pipelineIndex: Int) = apiImpl {
        val target = internalPipelineManager.pipelines.getOrNull(pipelineIndex)
            ?: throw IndexOutOfBoundsException("Pipeline index $pipelineIndex out of bounds")
        require(pipelineIndex != 0 && ownedPipelines.contains(target.clazz to target.source)) {
            "Plugin '$pluginNamespace' cannot remove pipeline not owned by it at index $pipelineIndex"
        }
        val removed = internalPipelineManager.pipelines.removeAt(pipelineIndex)
        ownedPipelines.remove(removed.clazz to removed.source)
        Unit
    }

    override fun removePipeline(
        pipelineClass: PipelineClass,
        source: PipelineSource
    ) = apiImpl {
        val internalSource = source.mapToInternal()
        for(i in internalPipelineManager.pipelines.indices.reversed()) {
            val p = internalPipelineManager.pipelines[i]
            if(p.clazz == pipelineClass && p.source == internalSource) {
                internalPipelineManager.pipelines.removeAt(i)
            }
        }
        ownedPipelines.remove(pipelineClass to internalSource)
        Unit
    }

    override fun removeAllPipelinesFrom(source: PipelineSource) = apiImpl {
        val internalSource = source.mapToInternal()
        internalPipelineManager.pipelines.removeIf {
            val matches = it.source == internalSource && ownedPipelines.contains(it.clazz to it.source)
            if (matches) ownedPipelines.remove(it.clazz to it.source)
            matches
        }
        Unit
    }

    override fun getIndexOf(
        pipelineClass: PipelineClass,
        source: PipelineSource
    ) = apiImpl {
        internalPipelineManager.getIndexOf(pipelineClass, source.mapToInternal())
    }

    override fun getPipelineDataOf(source: PipelineSource) = apiImpl {
        internalPipelineManager.getPipelinesFrom(source.mapToInternal()).map {
            PipelineData(it.source.mapToApi(), it.clazz, it.hidden)
        }
    }

    override fun changePipelineAnonymous(
        pipelineClass: PipelineClass,
        force: Boolean
    ) = apiImpl {
        if(force) {
            internalPipelineManager.forceChangePipelineAnonymous(pipelineClass)
        } else {
            internalPipelineManager.changePipelineAnonymous(pipelineClass)
        }
    }

    override fun changePipeline(pipelineIndex: Int, force: Boolean) = apiImpl {
        if(force) {
            internalPipelineManager.forceChangePipeline(pipelineIndex)
        } else {
            internalPipelineManager.changePipeline(pipelineIndex)
        }
    }

    override fun reloadCurrentPipeline() = apiImpl {
        internalPipelineManager.reloadPipelineByName()
    }

    override fun addPipelineInstantiator(instantiatorFor: Class<*>, instantiator: PipelineInstantiatorApi) = apiImpl(instantiator) {
        val delegate = EOCVSimPipelineInstantiatorApiDelegate(instantiator)
        internalPipelineManager.addInstantiator(instantiatorFor, delegate)
        ownedInstantiators.add(instantiatorFor to delegate)
        Unit
    }

    override fun setPipelineAction(
        pipelineClass: Class<*>,
        action: PipelineActionDescriptor?
    ) = apiImpl {
        if (action == null) {
            ownedActionClasses.remove(pipelineClass)
        } else if (!ownedActionClasses.contains(pipelineClass)) {
            ownedActionClasses.add(pipelineClass)
        }
        internalPipelineManager.setPipelineAction(pipelineClass, action)
    }

    override fun getPipelineAction(pipelineClass: Class<*>): PipelineActionDescriptor? = apiImpl {
        internalPipelineManager.getPipelineAction(pipelineClass)
    }

    override val activePipelineControl: PipelineControlInfo? by liveApiField {
        internalPipelineManager.activeControlInfo
    }

    override fun acquirePipelineControl(
        reason: String,
        label: String?,
        ttlMs: Long,
        suppressOutputPrompts: Boolean,
        onReleaseRequested: (() -> Unit)?
    ): PipelineControlHandle = apiImpl {
        val handle = internalPipelineManager.acquireControl(
            ownerNamespace = pluginNamespace,
            ownerLabel = label?.takeIf { it.isNotBlank() } ?: pluginDefaultLabel,
            reason = reason,
            ttlMs = ttlMs,
            suppressOutputPrompts = suppressOutputPrompts,
            onReleaseRequested = onReleaseRequested
        )
        ownedControlHandles.add(handle)
        handle
    }

    override fun releasePipelineControl(): Boolean = apiImpl {
        val ctrl = internalPipelineManager.activeControlInfo ?: return@apiImpl false
        if (ctrl.ownerNamespace != pluginNamespace) {
            return@apiImpl false
        }
        internalPipelineManager.releaseControl(invokeCallback = true)
    }

    override fun pollStatistics() = apiImpl {
        val stats = internalPipelineManager.pipelineStatisticsCalculator

        Statistics(
            stats.avgFps.toDouble(),
            stats.avgPipelineTime.toDouble(),
            stats.avgOverheadTime.toDouble(),
            stats.avgTotalFrameTime.toDouble()
        )
    }

    override fun disableApi() {
        var removedAnyPipeline = false
        for ((clazz, source) in ownedPipelines) {
            val removed = internalPipelineManager.pipelines.removeIf {
                it.clazz == clazz && it.source == source
            }
            if (removed) {
                removedAnyPipeline = true
                if (internalPipelineManager.currentPipelineData?.let { it.clazz == clazz && it.source == source } == true) {
                    internalPipelineManager.requestChangePipeline(0)
                }
            }
        }
        ownedPipelines.clear()

        for ((clazz, delegate) in ownedInstantiators) {
            internalPipelineManager.removeInstantiator(clazz, delegate)
        }
        ownedInstantiators.clear()

        for (clazz in ownedActionClasses) {
            internalPipelineManager.removePipelineAction(clazz)
        }
        ownedActionClasses.clear()

        for (handle in ownedControlHandles) {
            runCatching { handle.release() }
        }
        ownedControlHandles.clear()

        if (removedAnyPipeline) {
            internalPipelineManager.onPipelineListRefresh.run()
        }
    }
}

private fun PipelineSource.mapToInternal() = when(this) {
    PipelineSource.CLASSPATH -> com.github.serivesmejia.eocvsim.pipeline.PipelineSource.CLASSPATH
    PipelineSource.RUNTIME -> com.github.serivesmejia.eocvsim.pipeline.PipelineSource.COMPILED_ON_RUNTIME
    PipelineSource.PLUGIN -> com.github.serivesmejia.eocvsim.pipeline.PipelineSource.PLUGIN
    PipelineSource.ANONYMOUS -> com.github.serivesmejia.eocvsim.pipeline.PipelineSource.ANONYMOUS
}
private fun com.github.serivesmejia.eocvsim.pipeline.PipelineSource.mapToApi() = when(this) {
    com.github.serivesmejia.eocvsim.pipeline.PipelineSource.CLASSPATH -> PipelineSource.CLASSPATH
    com.github.serivesmejia.eocvsim.pipeline.PipelineSource.COMPILED_ON_RUNTIME -> PipelineSource.RUNTIME
    com.github.serivesmejia.eocvsim.pipeline.PipelineSource.PLUGIN -> PipelineSource.PLUGIN
    com.github.serivesmejia.eocvsim.pipeline.PipelineSource.ANONYMOUS -> PipelineSource.ANONYMOUS
}

private fun PipelineManagerApi.PipelinePauseReason.mapToInternal() = when(this) {
    PipelineManagerApi.PipelinePauseReason.NOT_PAUSED -> PipelineManager.PauseReason.NOT_PAUSED
    PipelineManagerApi.PipelinePauseReason.USER_REQUESTED -> PipelineManager.PauseReason.USER_REQUESTED
    PipelineManagerApi.PipelinePauseReason.IMAGE_SINGLE_SHOT -> PipelineManager.PauseReason.IMAGE_ONE_ANALYSIS
}
private fun PipelineManager.PauseReason.mapToApi() = when(this) {
    PipelineManager.PauseReason.NOT_PAUSED -> PipelineManagerApi.PipelinePauseReason.NOT_PAUSED
    PipelineManager.PauseReason.USER_REQUESTED -> PipelineManagerApi.PipelinePauseReason.USER_REQUESTED
    PipelineManager.PauseReason.IMAGE_ONE_ANALYSIS -> PipelineManagerApi.PipelinePauseReason.IMAGE_SINGLE_SHOT
}
