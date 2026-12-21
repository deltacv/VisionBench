/*
 * Copyright (c) 2021 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.pipeline.compiled

import com.github.serivesmejia.eocvsim.BuildInfo
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.pipeline.PipelineSource
import com.github.serivesmejia.eocvsim.util.StrUtil
import com.github.serivesmejia.eocvsim.util.SysUtil
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import org.deltacv.common.util.loggerForThis
import com.github.serivesmejia.eocvsim.workspace.config.WorkspaceConfig
import com.github.serivesmejia.eocvsim.workspace.config.WorkspaceConfigLoader
import com.github.serivesmejia.eocvsim.workspace.util.template.DefaultWorkspaceTemplate
import com.qualcomm.robotcore.util.ElapsedTime
import kotlinx.coroutines.*
import java.io.File

import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import com.github.serivesmejia.eocvsim.util.orchestration.initDependency
import com.github.serivesmejia.eocvsim.util.orchestration.OrchestrableSubsystemBase
import com.github.serivesmejia.eocvsim.workspace.WorkspaceManager
import org.koin.core.qualifier.named

class CompiledPipelineManager : OrchestrableSubsystemBase(), KoinComponent {

    private val onMainLoop: EventHandler by inject(named("onMainLoop"))
    private val scope: CoroutineScope by inject()

    private val pipelineManager: PipelineManager by inject()
    val workspaceManager: WorkspaceManager by inject()

    init {
        initDependency<WorkspaceManager>()
    }

    companion object {
        val logger by loggerForThis()

        val DEF_WORKSPACE_FOLDER  = File(SysUtil.getEOCVSimFolder(), File.separator + "default_workspace").apply {
            if(!exists()) {
                mkdir()
                DefaultWorkspaceTemplate.extractToIfEmpty(this)
            } else {
                val loader = WorkspaceConfigLoader(this)
                val config = loader.loadWorkspaceConfig()

                if(config?.eocvSimVersion != BuildInfo.STANDARD_VERSION_STRING) {
                    logger.info("Updating default workspace template files for new version without deleting user files")
                    DefaultWorkspaceTemplate.extractTo(this)
                    loader.saveWorkspaceConfig(config ?: WorkspaceConfig())
                }
            }
        }

        val COMPILER_FOLDER       = File(SysUtil.getEOCVSimFolder(), File.separator + "compiler").mkdirLazy()

        val SOURCES_OUTPUT_FOLDER = File(COMPILER_FOLDER, File.separator + "gen_src").mkdirLazy()
        val CLASSES_OUTPUT_FOLDER = File(COMPILER_FOLDER, File.separator + "out_classes").mkdirLazy()
        val JARS_OUTPUT_FOLDER    = File(COMPILER_FOLDER, File.separator + "out_jars").mkdirLazy()

        val PIPELINES_OUTPUT_JAR  = File(JARS_OUTPUT_FOLDER, File.separator + "pipelines.jar")
        val WORKSPACE_STAMP_FILE  = File(COMPILER_FOLDER, File.separator + "workspace.stamp")
    }

    val logger by loggerForThis()

    var currentPipelineClassLoader: PipelineClassLoader? = null
        private set

    val onBuildStart = EventHandler("CompiledPipelineManager-OnBuildStart")
    val onBuildEnd   = EventHandler("CompiledPipelineManager-OnBuildEnd")
    val onBuildOutputRequested = EventHandler("CompiledPipelineManager-OnBuildOutputRequested")
    val onCompilerUnsupported  = EventHandler("CompiledPipelineManager-OnCompilerUnsupported")

    var lastBuildResult: PipelineCompileResult? = null
        private set
    var lastBuildOutputMessage: String? = null
        private set

    var isBuildRunning = false
        private set

    override suspend fun init() {
        logger.info("Initializing...")

        if (!workspaceManager.workspaceConfig.javaCompilationEnabled) {
            handleJavaCompilationDisabled()
        } else {
            val currentStamp = computeWorkspaceStamp()
            if (PIPELINES_OUTPUT_JAR.exists() && WORKSPACE_STAMP_FILE.exists() && WORKSPACE_STAMP_FILE.readText() == currentStamp) {
                logger.info("Workspace unchanged, loading cached pipelines.jar without recompiling")
                loadFromPipelinesJar()
                lastBuildResult = PipelineCompileResult(PipelineCompileStatus.SUCCESS, "Loaded cached pipelines.jar")
                lastBuildOutputMessage = "Loaded cached pipelines.jar"
                onBuildEnd.callRightAway = EventHandler.CallRightAway.InPlace
                onBuildEnd.run()
            } else {
                asyncBuild()
            }
        }

        workspaceManager.onWorkspaceChange {
            if (workspaceManager.workspaceConfig.javaCompilationEnabled) {
                asyncBuild()
            } else {
                handleJavaCompilationDisabled()
            }
        }
    }

    fun handleJavaCompilationDisabled() {
        currentPipelineClassLoader = null
        deleteJarFile()

        pipelineManager.requestRemoveAllPipelinesFrom(
            PipelineSource.COMPILED_ON_RUNTIME,
            refreshGuiPipelineList = false,
            changeToDefaultIfRemoved = false
        )
        pipelineManager.onUpdate.once {
            pipelineManager.onPipelineListRefresh.run()
            pipelineManager.reloadPipelineByName()
        }

        lastBuildResult = PipelineCompileResult(
            PipelineCompileStatus.NO_SOURCE,
            "Java compilation is disabled for this project"
        )
        lastBuildOutputMessage = "Java compilation is disabled for this project"
        onBuildEnd.callRightAway = EventHandler.CallRightAway.InPlace
        onBuildEnd.run()
    }

    private fun computeWorkspaceStamp(): String {
        val wsPath = workspaceManager.workspaceFile.absolutePath
        val srcFiles = workspaceManager.sourceFiles
        val resFiles = workspaceManager.resourceFiles
        val maxSrcMod = srcFiles.maxOfOrNull { it.lastModified() } ?: 0L
        val maxResMod = resFiles.maxOfOrNull { it.lastModified() } ?: 0L
        return "$wsPath|${srcFiles.size}:$maxSrcMod|${resFiles.size}:$maxResMod"
    }

    @OptIn(DelicateCoroutinesApi::class)
    suspend fun uncheckedBuild(): PipelineCompileResult {
        if(isBuildRunning) return PipelineCompileResult(
            PipelineCompileStatus.FAILED, "A build is already running"
        )

        workspaceManager.reloadConfig()

        if (!workspaceManager.workspaceConfig.javaCompilationEnabled) {
            handleJavaCompilationDisabled()
            return lastBuildResult!!
        }

        isBuildRunning = true
        onBuildStart.run()

        if(!PipelineCompiler.IS_USABLE) {
            lastBuildResult = PipelineCompileResult(
                PipelineCompileStatus.FAILED,
                "Current JVM does not have a javac executable (a JDK is needed)"
            )
            lastBuildOutputMessage = null

            onBuildEnd.run()
            isBuildRunning = false

            return lastBuildResult!!
        }

        val absoluteSourcesPath = workspaceManager.sourcesAbsolutePath.toFile()
        logger.info("Building java files in workspace, at ${absoluteSourcesPath.absolutePath}")

        val runtime = ElapsedTime()

        val compiler = PipelineCompiler(
            absoluteSourcesPath, workspaceManager.sourceFiles,
            workspaceManager.resourcesAbsolutePath.toFile(), workspaceManager.resourceFiles
        )
        
        val result = compiler.compile(PIPELINES_OUTPUT_JAR)
        lastBuildResult = result

        val timeElapsed = String.format("%.2f", runtime.seconds())

        currentPipelineClassLoader = null
        val messageEnd = "(took $timeElapsed seconds)\n\n${result.message}".trim()

        pipelineManager.requestRemoveAllPipelinesFrom(
            PipelineSource.COMPILED_ON_RUNTIME,
            refreshGuiPipelineList = false,
            changeToDefaultIfRemoved = false
        )

        lastBuildOutputMessage = when(result.status) {
            PipelineCompileStatus.SUCCESS -> {
                WORKSPACE_STAMP_FILE.writeText(computeWorkspaceStamp())
                loadFromPipelinesJar()
                "Build successful $messageEnd"
            }
            PipelineCompileStatus.NO_SOURCE -> {
                //delete jar if we had no sources, the most logical outcome in this case
                deleteJarFile()
                pipelineManager.onPipelineListRefresh.run()

                "Build cancelled, no source files to compile $messageEnd"
            }
            else -> {
                deleteJarFile()
                "Build failed $messageEnd"
            }
        }

        pipelineManager.onUpdate.once {
            pipelineManager.onPipelineListRefresh.run()
            pipelineManager.reloadPipelineByName()
        }

        if(result.status == PipelineCompileStatus.SUCCESS) {
            logger.info("$lastBuildOutputMessage\n")
        } else {
            logger.warn("$lastBuildOutputMessage\n")

            if(result.status == PipelineCompileStatus.FAILED)
                onBuildOutputRequested.run()
        }

        onBuildEnd.callRightAway = EventHandler.CallRightAway.InPlace
        onBuildEnd.run()

        scope.launch {
            delay(1000)
            onBuildEnd.callRightAway = EventHandler.CallRightAway.Disabled
        }

        isBuildRunning = false

        return result
    }

    fun build() = try {
        runBlocking { uncheckedBuild() }
    } catch(e: Throwable) {
        isBuildRunning = false
        onBuildEnd.run()

        val stacktrace = StrUtil.fromException(e)
        lastBuildOutputMessage = """
            |Unexpected exception thrown while the build was running
            |
            |$stacktrace
            |   
            |If this seems like a bug, please open an issue in the EOCV-Sim github repo
        """.trimMargin()

        logger.error(lastBuildOutputMessage)

        lastBuildResult = PipelineCompileResult(PipelineCompileStatus.FAILED, lastBuildOutputMessage!!)

        onBuildOutputRequested.run()

        lastBuildResult!!
    }

    @JvmOverloads
    @OptIn(DelicateCoroutinesApi::class)
    fun asyncBuild(
        endCallback: (PipelineCompileResult) -> Unit = {}
    ) = scope.launch(Dispatchers.IO) {
        if (!workspaceManager.workspaceConfig.javaCompilationEnabled) {
            handleJavaCompilationDisabled()
            endCallback(lastBuildResult!!)
            return@launch
        }

        if(PipelineCompiler.IS_USABLE) {
            endCallback(build())
        } else {
            onCompilerUnsupported.run()
        }
    }

    val isCompilerSupported get() = PipelineCompiler.IS_USABLE

    private fun deleteJarFile() {
        if(PIPELINES_OUTPUT_JAR.exists()) PIPELINES_OUTPUT_JAR.delete()
        currentPipelineClassLoader = null
    }

    fun loadFromPipelinesJar() {
        if(!PIPELINES_OUTPUT_JAR.exists()) return

        logger.trace("Looking for pipelines in jar file {}", PIPELINES_OUTPUT_JAR)

        try {
            currentPipelineClassLoader = PipelineClassLoader(PIPELINES_OUTPUT_JAR)

            val pipelines = mutableListOf<Class<*>>()

            for(pipelineClass in currentPipelineClassLoader!!.pipelineClasses) {
                pipelines.add(pipelineClass)
                logger.trace("Added ${pipelineClass.simpleName} from jar")
            }

            pipelineManager.requestAddPipelineClasses(pipelines, PipelineSource.COMPILED_ON_RUNTIME, refreshGui = false)
        } catch(e: Exception) {
            logger.error("Uncaught exception thrown while loading jar $PIPELINES_OUTPUT_JAR", e)
        }
    }

}

private fun File.mkdirLazy() = apply { mkdir() }
