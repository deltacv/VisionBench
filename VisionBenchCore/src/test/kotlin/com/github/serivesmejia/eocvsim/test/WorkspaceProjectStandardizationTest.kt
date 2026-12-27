/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.test

import com.github.serivesmejia.eocvsim.EOCVSim
import com.github.serivesmejia.eocvsim.config.Config
import com.github.serivesmejia.eocvsim.config.ConfigLoader
import com.github.serivesmejia.eocvsim.config.ConfigManager
import com.github.serivesmejia.eocvsim.eocvSimEngineModule
import com.github.serivesmejia.eocvsim.eocvSimHeadlessModule
import com.github.serivesmejia.eocvsim.pipeline.PipelineManager
import com.github.serivesmejia.eocvsim.pipeline.PipelineSource
import com.github.serivesmejia.eocvsim.pipeline.compiled.CompiledPipelineManager
import com.github.serivesmejia.eocvsim.plugin.api.impl.EOCVSimApiImpl
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.util.io.EOCVSimFolder
import com.github.serivesmejia.eocvsim.workspace.WorkspaceManager
import com.github.serivesmejia.eocvsim.workspace.config.WorkspaceConfig
import com.github.serivesmejia.eocvsim.workspace.config.WorkspaceConfigLoader
import com.github.serivesmejia.eocvsim.workspace.util.template.DefaultWorkspaceTemplate
import com.github.serivesmejia.eocvsim.workspace.util.template.GradleWorkspaceTemplate
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.deltacv.eocvsim.plugin.EOCVSimPlugin
import org.deltacv.eocvsim.plugin.api.ApiDisabler
import org.deltacv.eocvsim.plugin.api.EOCVSimApi
import org.deltacv.eocvsim.plugin.api.PipelineManagerApi
import org.deltacv.eocvsim.plugin.api.WorkspaceActionDescriptor
import org.deltacv.eocvsim.plugin.api.WorkspaceCloseGuard
import org.deltacv.eocvsim.plugin.api.WorkspaceConfigDraft
import org.deltacv.eocvsim.plugin.api.WorkspaceTemplateDescriptor
import org.deltacv.eocvsim.plugin.exception.EOCVSimApiException
import org.deltacv.eocvsim.plugin.loader.PluginContext
import org.deltacv.eocvsim.plugin.loader.PluginInfo
import org.deltacv.eocvsim.plugin.loader.PluginLoader
import org.deltacv.eocvsim.plugin.loader.PluginSource
import org.deltacv.eocvsim.plugin.security.PluginSignature
import org.deltacv.eocvsim.sandbox.nio.SandboxFileSystem
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.opencv.core.Mat
import org.openftc.easyopencv.OpenCvPipeline
import java.io.File
import java.nio.file.Files

class WorkspaceProjectStandardizationTest : StringSpec({

    class DummyTestPlugin : EOCVSimPlugin() {
        override fun onLoad() {}
        override fun onEnable() {}
        override fun onDisable() {}
    }

    class SamplePluginPipeline : OpenCvPipeline() {
        override fun processFrame(input: Mat): Mat = input
    }

    class SampleCompiledPipeline : OpenCvPipeline() {
        override fun processFrame(input: Mat): Mat = input
    }

    class TestPluginLoader(
        override val pluginInfo: PluginInfo,
        override val hasSuperAccess: Boolean,
        private val pluginCreator: () -> EOCVSimPlugin = { DummyTestPlugin() }
    ) : PluginLoader() {
        override val pluginSource = PluginSource.EMBEDDED
        override var loaded = true
        override var enabled = true
        override var shouldEnable = true
        override val classpath: List<File> = emptyList()
        override lateinit var pluginClass: Class<*>
        override var plugin: EOCVSimPlugin? = null
        override lateinit var fileSystem: SandboxFileSystem
        override val signature = PluginSignature(false, null, 0L)
        override var eocvSimApi: EOCVSimApi? = null

        fun createAndBind(): Pair<EOCVSimPlugin, EOCVSimApiImpl> {
            val tempZip = Files.createTempFile("plugin-fs", ".zip")
            Files.deleteIfExists(tempZip)
            val emptyZipFs = java.nio.file.FileSystems.newFileSystem(
                java.net.URI.create("jar:" + tempZip.toUri()),
                mapOf("create" to "true")
            )
            emptyZipFs.close()
            fileSystem = SandboxFileSystem(tempZip, pluginInfo.hash())

            val ctx = PluginContext(this)
            PluginContext.pushContext(ctx)
            val p = try {
                pluginCreator()
            } finally {
                PluginContext.clearContext(null)
            }
            pluginClass = p::class.java
            plugin = p
            val api = EOCVSimApiImpl(p)
            eocvSimApi = api
            PluginContext.pushContext(ctx)
            PluginContext.clearContext(p)
            return p to api
        }

        override fun load() {}
        override fun enable() {}
        override fun disable() {}
        override fun kill() {
            if (::fileSystem.isInitialized && fileSystem.isOpen) fileSystem.close()
        }
        override fun requestSuperAccess(reason: String) = hasSuperAccess
    }

    fun startTestKoin(initialDir: File): Pair<org.koin.core.Koin, () -> Unit> {
        val koinApp = startKoin {
            modules(
                eocvSimEngineModule,
                eocvSimHeadlessModule,
                module {
                    single {
                        EOCVSim.Parameters().apply {
                            initialWorkspace = initialDir
                        }
                    }
                }
            )
        }
        val koin = koinApp.koin
        return koin to {
            runBlocking {
                runCatching { koin.get<WorkspaceManager>().destroy() }
            }
            stopKoin()
        }
    }

    "DefaultWorkspaceTemplate and GradleWorkspaceTemplate extract cleanly multiple times in a row" {
        val root = Files.createTempDirectory("visionbench-templates").toFile()
        try {
            val def1 = File(root, "def1").apply { mkdirs() }
            val def2 = File(root, "def2").apply { mkdirs() }
            val grad1 = File(root, "grad1").apply { mkdirs() }
            val grad2 = File(root, "grad2").apply { mkdirs() }

            DefaultWorkspaceTemplate.extractToIfEmpty(def1) shouldBe true
            DefaultWorkspaceTemplate.extractToIfEmpty(def2) shouldBe true
            GradleWorkspaceTemplate.extractToIfEmpty(grad1) shouldBe true
            GradleWorkspaceTemplate.extractToIfEmpty(grad2) shouldBe true

            File(grad1, "settings.gradle").readText().contains("grad1") shouldBe true
            File(grad2, "settings.gradle").readText().contains("grad2") shouldBe true
            File(grad1, "eocvsim_workspace.json").exists() shouldBe true
        } finally {
            root.deleteRecursively()
        }
    }

    "WorkspaceConfig schema v2 maintains v1 compatibility and preserves absent plugin configs" {
        val root = Files.createTempDirectory("visionbench-schema-v2").toFile()
        try {
            val loader = WorkspaceConfigLoader(root)
            // Legacy v1 file without schemaVersion, javaCompilationEnabled, or plugins
            loader.workspaceConfigFile.writeText(
                """
                {
                  "sourcesPath": "./src/main/java",
                  "resourcesPath": "./src/main/resources",
                  "excludedPaths": [],
                  "excludedFileExtensions": [],
                  "eocvSimVersion": "2.1.0"
                }
                """.trimIndent()
            )
            val v1Loaded = loader.loadWorkspaceConfig()
            v1Loaded shouldNotBe null
            v1Loaded!!.javaCompilationEnabled shouldBe true
            v1Loaded.plugins.size shouldBe 0

            // Unknown plugin block preservation across round-trip save
            loader.workspaceConfigFile.writeText(
                """
                {
                  "schemaVersion": 2,
                  "javaCompilationEnabled": false,
                  "sourcesPath": ".",
                  "resourcesPath": ".",
                  "excludedPaths": [],
                  "excludedFileExtensions": [],
                  "plugins": {
                    "org.example.absent": {
                      "enabled": true,
                      "paths": { "graphs": "plugin_graphs" },
                      "settings": { "customFlag": 42 }
                    }
                  }
                }
                """.trimIndent()
            )
            val loadedV2 = loader.loadWorkspaceConfig()!!
            loadedV2.javaCompilationEnabled shouldBe false
            loadedV2.plugins.containsKey("org.example.absent") shouldBe true

            loader.saveWorkspaceConfig(loadedV2)
            val reloaded = loader.loadWorkspaceConfig()!!
            reloaded.plugins["org.example.absent"]?.paths?.get("graphs") shouldBe "plugin_graphs"
            reloaded.plugins["org.example.absent"]?.settings?.get("customFlag") shouldBe 42
        } finally {
            root.deleteRecursively()
        }
    }

    "ConfigLoader provides non-null recentWorkspaces and ~/.eocvsim/projects fallback for legacy configs" {
        val root = Files.createTempDirectory("visionbench-legacy-cfg").toFile()
        try {
            val cfgFile = File(root, "legacy_config.json")
            cfgFile.writeText("""{"pauseOnImages": true}""")
            val loaded = ConfigLoader().loadFromFile(cfgFile)
            loaded shouldNotBe null
            loaded!!.recentWorkspaces shouldNotBe null
            loaded.lastProjectParentPath shouldBe EOCVSimFolder.projectsFolder.absolutePath

            val defaultCfg = Config()
            defaultCfg.lastProjectParentPath shouldBe EOCVSimFolder.projectsFolder.absolutePath
        } finally {
            root.deleteRecursively()
        }
    }

    "WorkspaceManager loads config before onWorkspaceChange, tracks recents, excludes plugin paths, and enforces close guards" {
        val root = Files.createTempDirectory("visionbench-wm-test").toFile()
        val projA = File(root, "ProjA").apply { mkdirs() }
        val projB = File(root, "ProjB").apply { mkdirs() }
        File(projB, "eocvsim_workspace.json").writeText(
            """
            {
              "schemaVersion": 2,
              "javaCompilationEnabled": false,
              "sourcesPath": ".",
              "resourcesPath": ".",
              "plugins": {
                "vendor:plug": {
                  "enabled": true,
                  "paths": { "graphs": "plugin_graphs" }
                }
              }
            }
            """.trimIndent()
        )
        File(projB, "plugin_graphs/my_graph.graph").apply {
            parentFile.mkdirs()
            writeText("graph-data")
        }
        File(projB, "res.txt").writeText("resource-data")

        val (koin, cleanup) = startTestKoin(projA)
        try {
            val wm = koin.get<WorkspaceManager>()
            val configManager = koin.get<ConfigManager>()
            val savedConfigBackup = configManager.config.workspacePath
            val savedRecentsBackup = ArrayList(configManager.config.recentWorkspaces)

            var observedJavaEnabledInHook: Boolean? = null
            wm.onWorkspaceChange.attach {
                observedJavaEnabledInHook = wm.workspaceConfig.javaCompilationEnabled
            }

            wm.workspaceFile = projA
            wm.isDefaultWorkspace shouldBe false

            wm.workspaceFile = projB
            observedJavaEnabledInHook shouldBe false
            wm.resourceFiles.map { it.name } shouldContain "res.txt"
            wm.resourceFiles.map { it.name } shouldNotContain "my_graph.graph"
            configManager.config.recentWorkspaces.first() shouldBe projB.canonicalFile.absolutePath

            // Close guard veto
            var allowClose = false
            val guard = WorkspaceCloseGuard { fs ->
                fs.isOpen shouldBe true
                allowClose
            }
            wm.registerCloseGuard(guard)
            wm.requestSetWorkspace(projA) shouldBe false
            wm.workspaceFile.canonicalFile shouldBe projB.canonicalFile

            allowClose = true
            wm.requestSetWorkspace(projA) shouldBe true
            wm.workspaceFile.canonicalFile shouldBe projA.canonicalFile
            wm.unregisterCloseGuard(guard)

            // Restore user config
            configManager.config.workspacePath = savedConfigBackup
            configManager.config.recentWorkspaces = savedRecentsBackup
            configManager.saveToFile()
        } finally {
            cleanup()
            root.deleteRecursively()
        }
    }

    "WorkspaceApiImpl works without SuperAccess, suppresses self-echo, isolates plugins, and cleans up on disableApi" {
        val root = Files.createTempDirectory("visionbench-wapi-test").toFile()
        val proj1 = File(root, "Proj1").apply { mkdirs() }
        val proj2 = File(root, "Proj2").apply { mkdirs() }

        val (koin, cleanup) = startTestKoin(proj1)
        val loaderA = TestPluginLoader(PluginInfo("PlugA", "1.0", "AuthorA", "", "com.example.pluga.Dummy", "", false), hasSuperAccess = false)
        val loaderB = TestPluginLoader(PluginInfo("PlugB", "1.0", "AuthorB", "", "com.example.plugb.Dummy", "", false), hasSuperAccess = false)

        try {
            val wm = koin.get<WorkspaceManager>()
            val pm = koin.get<PipelineManager>()
            val cpm = koin.get<CompiledPipelineManager>()
            val onMainLoop = koin.get<EventHandler>(named("onMainLoop"))

            wm.workspaceFile = proj1
            wm.awaitFileWatcherReady() shouldBe true

            val (_, apiA) = loaderA.createAndBind()
            val (_, apiB) = loaderB.createAndBind()

            val wApiA = apiA.workspaceApi
            val wApiB = apiB.workspaceApi

            // Privileged host calls require SuperAccess
            shouldThrow<EOCVSimApiException> { wApiA.workspaceFile }
            shouldThrow<EOCVSimApiException> { wApiA.setWorkspace(proj2) }
            shouldThrow<EOCVSimApiException> { wApiA.createWorkspace(proj2, "default") {} }

            // Standard project NIO + config + template + action registration work WITHOUT SuperAccess
            val oldFsA = wApiA.projectFileSystem
            oldFsA.isOpen shouldBe true

            wApiA.registerTemplate(object : WorkspaceTemplateDescriptor() {
                override val id = "custom-tpl"
                override val name = "Custom Template"
                override val description = "Plugin template"
                override fun extractTo(targetFs: SandboxFileSystem, config: WorkspaceConfigDraft): Boolean {
                    config.javaCompilationEnabled = false
                    config.pluginPaths["graphs"] = "custom_dir"
                    targetFs.writeText("custom_dir/init.txt", "ok")
                    return true
                }
            })

            wApiA.registerProjectAction(WorkspaceActionDescriptor("act-1", "Do Something", onAction = {}))

            // Anti-echo: A writes -> B receives event, A does not
            var hitsA = 0
            var hitsB = 0
            wApiA.onWorkspaceFilesChangeHook.attach { hitsA++ }
            wApiB.onWorkspaceFilesChangeHook.attach { hitsB++ }

            oldFsA.writeText("plugin_a_file.txt", "hello")
            val watcherDeadline = System.currentTimeMillis() + 12_000L
            runBlocking {
                while (hitsB == 0 && System.currentTimeMillis() < watcherDeadline) {
                    delay(50)
                }
                // Give a brief window to ensure any duplicate/echo for A would also have arrived
                delay(150)
            }
            hitsA shouldBe 0
            hitsB shouldBe 1
            wApiB.lastChangedPaths.map { it.toString() } shouldContain "/plugin_a_file.txt"

            // Switch project -> oldFsA must be closed BEFORE onWorkspaceChangeHook fires
            var wasOldFsClosedInHook = false
            wApiA.onWorkspaceChangeHook.attach {
                wasOldFsClosedInHook = !oldFsA.isOpen
            }
            wm.workspaceFile = proj2
            wasOldFsClosedInHook shouldBe true
            wApiA.projectFileSystem.isOpen shouldBe true

            // Create workspace from plugin template
            val proj3 = File(root, "Proj3")
            var createdOk: Boolean? = null
            wm.createWorkspaceWithTemplateAsync(proj3, "custom-tpl") { createdOk = it }
            val createDeadline = System.currentTimeMillis() + 5_000L
            runBlocking {
                while (createdOk == null && System.currentTimeMillis() < createDeadline) {
                    delay(25)
                    onMainLoop.run()
                }
            }
            createdOk shouldBe true
            wm.workspaceFile.canonicalFile shouldBe proj3.canonicalFile
            wm.workspaceConfig.javaCompilationEnabled shouldBe false
            File(proj3, "custom_dir/init.txt").readText() shouldBe "ok"

            // PipelineSource.PLUGIN survives Java compilation disabled cleanup
            pm.addPipelineClass(SampleCompiledPipeline::class.java, PipelineSource.COMPILED_ON_RUNTIME)
            apiA.pipelineManagerApi.addPipelineClass(SamplePluginPipeline::class.java, PipelineManagerApi.PipelineSource.PLUGIN)
            cpm.handleJavaCompilationDisabled()
            pm.onUpdate.run()
            pm.pipelines.any { it.source == PipelineSource.COMPILED_ON_RUNTIME } shouldBe false
            pm.pipelines.any { it.source == PipelineSource.PLUGIN && it.clazz == SamplePluginPipeline::class.java } shouldBe true

            // Disable plugin A -> cleans templates, actions, pipelines, and invalidates API
            ApiDisabler.disableApis(apiA)
            wm.registeredTemplates.none { it.id == "custom-tpl" } shouldBe true
            wm.registeredActions.none { it.id == "act-1" } shouldBe true
            pm.pipelines.none { it.clazz == SamplePluginPipeline::class.java } shouldBe true

            shouldThrow<EOCVSimApiException> { wApiA.projectFileSystem }
            shouldThrow<EOCVSimApiException> { wApiA.projectName }
        } finally {
            loaderA.kill()
            loaderB.kill()
            cleanup()
            root.deleteRecursively()
        }
    }

    "PipelineControlHandle enforces exclusive control, renews watchdog, expires on timeout, and releases on disableApi" {
        val root = Files.createTempDirectory("visionbench-pctl-test").toFile()
        val (koin, cleanup) = startTestKoin(root)
        val loader = TestPluginLoader(
            PluginInfo("PlugCtl", "1.0", "AuthorCtl", "", "org.example.ctl.Dummy", "", false),
            hasSuperAccess = false
        )

        try {
            val pm = koin.get<PipelineManager>()
            val (_, api) = loader.createAndBind()
            val pApi = api.pipelineManagerApi

            var releaseCallbackHits = 0
            val handle = pApi.acquirePipelineControl(
                reason = "Live Previz",
                ttlMs = 600L,
                onReleaseRequested = { releaseCallbackHits++ }
            )

            handle.isActive shouldBe true
            val info = pm.activeControlInfo
            info?.ownerNamespace shouldBe "com.github.serivesmejia.eocvsim.test"
            info?.reason shouldBe "Live Previz"

            // Renew keeps lease alive past initial TTL
            runBlocking { delay(350) }
            handle.renew()
            runBlocking { delay(350) }
            pm.activeControlInfo?.ownerNamespace shouldBe "com.github.serivesmejia.eocvsim.test"

            // Letting watchdog expire without renew releases the lock
            runBlocking { delay(700) }
            pm.activeControlInfo shouldBe null
            handle.isActive shouldBe false

            // Re-acquire and release via host (invokes callback)
            pApi.acquirePipelineControl(reason = "Live Previz 2", ttlMs = 2000L, onReleaseRequested = { releaseCallbackHits++ })
            pm.releaseControl(invokeCallback = true) shouldBe true
            releaseCallbackHits shouldBe 1
            pm.activeControlInfo shouldBe null

            // Re-acquire and disable API -> releases automatically
            val handle3 = pApi.acquirePipelineControl(reason = "Live Previz 3", ttlMs = 2000L)
            pm.activeControlInfo?.ownerNamespace shouldBe "com.github.serivesmejia.eocvsim.test"
            ApiDisabler.disableApis(api)
            pm.activeControlInfo shouldBe null
            handle3.isActive shouldBe false
        } finally {
            loader.kill()
            cleanup()
            root.deleteRecursively()
        }
    }
})
