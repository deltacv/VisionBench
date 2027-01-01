/*
 * Copyright (c) 2024 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.eocvsim.plugin.loader

import com.github.serivesmejia.eocvsim.BuildInfo
import com.github.serivesmejia.eocvsim.EOCVSim
import com.github.serivesmejia.eocvsim.LifecycleSignal
import com.github.serivesmejia.eocvsim.config.ConfigManager
import com.github.serivesmejia.eocvsim.util.event.EventHandler
import com.github.serivesmejia.eocvsim.plugin.api.impl.EOCVSimApiImpl
import com.github.serivesmejia.eocvsim.plugin.output.PluginDialogSignal
import com.github.serivesmejia.eocvsim.plugin.output.PluginOutputHandler
import com.github.serivesmejia.eocvsim.util.InitClasspathScan
import com.github.serivesmejia.eocvsim.util.orchestration.initDependency
import com.github.serivesmejia.eocvsim.util.orchestration.OrchestrableSubsystemBase
import org.deltacv.common.util.loggerForThis
import org.deltacv.eocvsim.plugin.EOCVSimPlugin
import org.deltacv.eocvsim.plugin.security.superaccess.SuperAccessDaemon
import org.deltacv.eocvsim.plugin.security.superaccess.SuperAccessDaemonClient
import org.deltacv.eocvsim.plugin.security.toMutable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import java.io.File
import kotlin.getValue
import kotlin.properties.Delegates

/**
 * Manages the loading, enabling and disabling of plugins
 */
class PluginManager : OrchestrableSubsystemBase(), KoinComponent {

    private val classpathScan: InitClasspathScan by initDependency<InitClasspathScan>(inject())
    private val configManager: ConfigManager by initDependency(inject())
    private val parameters: EOCVSim.Parameters by inject()

    private val onInitFinished: EventHandler by inject(named("onInitFinished"))
    private val outputHandler: PluginOutputHandler by inject()

    private val lifecycleChannel: Channel<LifecycleSignal> by inject(named("lifecycle"))

    companion object {
        val PLUGIN_FOLDER = org.deltacv.eocvsim.plugin.PLUGIN_FOLDER
        val PLUGIN_CACHING_FOLDER = org.deltacv.eocvsim.plugin.PLUGIN_CACHING_FOLDER
        val FILESYSTEMS_FOLDER = org.deltacv.eocvsim.plugin.FILESYSTEMS_FOLDER

        const val GENERIC_SUPERACCESS_WARN =
            "Plugins run in a restricted environment by default. <b>SuperAccess will grant full system access. Ensure you trust the authors before accepting.</b>"
        const val GENERIC_LAWYER_YEET =
            "<br><br>By accepting, you acknowledge that deltacv is not responsible for damages caused by third-party plugins."
    }

    val logger by loggerForThis()

    val superAccessDaemonClient by lazy {
        val prompter = getKoin().getOrNull<com.github.serivesmejia.eocvsim.util.ports.SuperAccessPrompter>()
            ?: com.github.serivesmejia.eocvsim.util.ports.SuperAccessPrompter.None
        SuperAccessDaemonClient(
            autoacceptOnTrusted = configManager.config.autoAcceptSuperAccessOnTrusted,
            prompter = prompter
        )
    }

    private val loadedPluginHashes = mutableListOf<String>()

    private val _pluginFiles = mutableListOf<File>()

    /**
     * List of plugin files in the plugins folder
     */
    val pluginFiles get() = _pluginFiles.toList()

    private val _loaders = mutableListOf<PluginLoader>()
    val loaders get() = _loaders.toList()

    private var enableTimestamp by Delegates.notNull<Long>()
    private var isEnabled = false

    /**
     * Provides EOCV-Sim API instances for plugins
     */
    val eocvSimApiProvider = EOCVSimApiProvider { plugin -> EOCVSimApiImpl(plugin) }

    /**
     * Initializes the plugin manager
     * Loads all plugin files in the plugins folder
     * Creates a PluginLoader for each plugin file
     * and stores them in the loaders map
     * @see PluginLoader
     */
    override suspend fun init() {
        onInitFinished {
            outputHandler.sendDialogSignal(PluginDialogSignal.Hide)
        }

        outputHandler.sendOutputLine("Initializing PluginManager")

        val devPluginKeys = mutableSetOf<Pair<String, String>>()
        val devPluginHashes = mutableSetOf<String>()

        for (devPluginFile in parameters.devPlugins) {
            try {
                val loader = FilePluginLoaderImpl(
                    pluginFile = devPluginFile,
                    pluginSource = PluginSource.FILE,
                    pluginManager = this,
                    outputHandler = outputHandler
                )

                loader.fetchInfoFromToml()
                _loaders.add(loader)
                devPluginHashes.add(loader.hash())
                devPluginKeys.add(loader.pluginInfo.name.lowercase() to loader.pluginInfo.author.lowercase())
                logger.info("Added dev plugin '${loader.pluginInfo.nameWithVersionAndAuthor}' from ${devPluginFile.absolutePath}")
            } catch (e: Throwable) {
                outputHandler.sendOutputLine("Failure creating dev PluginLoader for ${devPluginFile.name}: ${e.message}")
                logger.error("Failure creating dev PluginLoader for ${devPluginFile.name}", e)
            }
        }

        val pluginFilesInFolder = PLUGIN_FOLDER.listFiles()?.let {
            it.filter { file -> file.extension == "jar" }
        } ?: emptyList()

        if (configManager.config.flags.getOrDefault("startFreshPlugins", false)) {
            logger.warn("startFreshPlugins = true, deleting all plugins in the plugins folder")

            for (file in pluginFilesInFolder) {
                file.delete()
            }

            configManager.config.flags["startFreshPlugins"] = false
            configManager.saveToFile()
        } else {
            _pluginFiles.addAll(pluginFilesInFolder)
        }

        if (pluginFiles.isEmpty() && parameters.devPlugins.isEmpty()) {
            outputHandler.sendOutputLine("No plugin files to load")
        }

        for (pluginFile in pluginFiles) {
            try {
                val loader = FilePluginLoaderImpl(
                    pluginFile = pluginFile,
                    pluginSource = PluginSource.FILE,
                    pluginManager = this,
                    outputHandler = outputHandler
                )

                loader.fetchInfoFromToml()
                val key = loader.pluginInfo.name.lowercase() to loader.pluginInfo.author.lowercase()
                if (loader.hash() in devPluginHashes || key in devPluginKeys) {
                    logger.warn("Skipped loading '${loader.pluginInfo.nameWithVersionAndAuthor}' from plugins folder, overridden by dev plugin")
                    continue
                }
                _loaders.add(loader)
            } catch (e: Throwable) {
                outputHandler.sendOutputLine("Failure creating PluginLoader for ${pluginFile.name}: ${e.message}")
                logger.error("Failure creating PluginLoader for ${pluginFile.name}", e)
            }
        }

        enableTimestamp = System.currentTimeMillis()
        isEnabled = true

        for(uri in classpathScan.scanResult!!.embeddedPlugins) {
            val loader = EmbeddedFilePluginLoader(uri.toURL(), pluginManager = this, outputHandler = outputHandler)
            val alreadyLoaded = _loaders.any { existing ->
                existing.hash() == loader.hash() ||
                    (existing.pluginInfo.name.equals(loader.pluginInfo.name, ignoreCase = true) &&
                        existing.pluginInfo.author.equals(loader.pluginInfo.author, ignoreCase = true))
            }
            if(!alreadyLoaded) {
                _loaders.add(loader)
                logger.info("Added $uri from embedded_plugins")
            } else {
                logger.warn("Skipped loading '${loader.pluginInfo.nameWithVersionAndAuthor}' from embedded_plugins, already loaded from another source")
            }
        }

        loadPlugins()
    }

    override suspend fun destroy() {
        disablePlugins()
    }

    private fun <T : EOCVSimPlugin> addEmbeddedPlugin(
        pluginInfo: PluginInfo,
        pluginClass: Class<T>
    ) {
        val tempLoader = EmbeddedPluginLoader(pluginInfo, pluginClass, eocvSimApiProvider)

        logger.info("Adding embedded plugin: ${pluginInfo.nameWithVersionAndAuthor}")
        _loaders.add(tempLoader)
    }

    /**
     * Loads all plugins
     * @see PluginLoader.load
     */
    private fun loadPlugins() {
        for (loader in _loaders.toTypedArray()) {
            try {
                val hash = loader.hash()

                if (hash in loadedPluginHashes) {
                    val source = when (loader.pluginSource) {
                        PluginSource.FILE -> "plugins folder"
                        PluginSource.EMBEDDED -> "embedded plugin"
                    }

                    outputHandler.sendDialogSignal(PluginDialogSignal.ShowOutput)
                    outputHandler.sendOutputLine("Plugin ${loader.pluginInfo.nameWithVersion} is already loaded. Please delete the duplicate from the $source !")
                    return
                }

                loader.load()
                loadedPluginHashes.add(hash)
            } catch (e: Throwable) {
                outputHandler.sendDialogSignal(PluginDialogSignal.ShowOutput)
                outputHandler.sendOutputLine("-- Failure loading ${loader.pluginInfo.nameWithVersion} --")
                outputHandler.sendOutputLine("'$e'")

                logger.error("Failure loading ${loader.pluginInfo.nameWithVersion}", e)

                outputHandler.sendDialogSignal(PluginDialogSignal.EnableContinue)
                runBlocking {
                    outputHandler.waitForContinuation(15000L)
                }
                outputHandler.sendDialogSignal(PluginDialogSignal.DisableContinue)

                _loaders.remove(loader)
                loader.kill()
            }
        }
    }

    /**
     * Enables all plugins
     * @see PluginLoader.enable
     */
    fun enablePlugins() {
        for (loader in _loaders) {
            try {
                loader.enable()
            } catch (e: Throwable) {
                outputHandler.sendOutputLine("Failure enabling ${loader.pluginInfo.nameWithVersion}: ${e.message}")
                logger.error("Failure enabling ${loader.pluginInfo.nameWithVersion}", e)
                loader.kill()
            }
        }
    }

    /**
     * Disables all plugins
     * @see PluginLoader.disable
     */
    @Synchronized
    fun disablePlugins() {
        if (!isEnabled) return

        for (loader in _loaders) {
            try {
                loader.disable()
            } catch (e: Throwable) {
                outputHandler.sendOutputLine("Failure disabling ${loader.pluginInfo.nameWithVersion}: ${e.message}")
                logger.error("Failure disabling ${loader.pluginInfo.nameWithVersion}", e)
                loader.kill()
            }
        }

        isEnabled = false
    }

    /**
     * Requests super access for a plugin loader
     *
     * @param loader the plugin loader to request super access for
     * @param reason the reason for requesting super access
     * @return true if super access was granted, false otherwise
     */
    fun requestSuperAccessFor(loader: PluginLoader, reason: String): Boolean {
        if (loader.hasSuperAccess) {
            outputHandler.sendOutputLine("Plugin ${loader.pluginInfo.name} v${loader.pluginInfo.version} already has super access")
            return true
        }

        val signature = loader.signature

        outputHandler.sendOutputLine("Requesting super access for ${loader.pluginInfo.name} v${loader.pluginInfo.version}")

        if (loader is FilePluginLoaderImpl) {
            var access = false

            superAccessDaemonClient.sendRequest(
                SuperAccessDaemon.SuperAccessMessage.Request(
                    loader.pluginFile.absolutePath,
                    signature.toMutable(),
                    reason
                )
            ) {
                access = it
                outputHandler.signalContinuation()
            }

            runBlocking {
                outputHandler.waitForContinuation(0L) // Wait indefinitely.
            }

            outputHandler.sendOutputLine("Super access for ${loader.pluginInfo.nameWithVersion} was ${if (access) "granted" else "denied"}")

            return access
        } else {
            outputHandler.sendOutputLine("Super access for ${loader.pluginInfo.nameWithVersion} is automatically determined, it was ${if (loader.hasSuperAccess) "granted" else "denied"}")
            return loader.hasSuperAccess
        }
    }

    fun hasSuperAccess(pluginFile: File) = superAccessDaemonClient.checkAccess(pluginFile)

    val hasPendingSuperAccessRequest: Boolean get() = superAccessDaemonClient.hasActiveRequest
    val superAccessDaemonHttpPort: Int? get() = superAccessDaemonClient.daemonHttpPort
    val superAccessDaemonHttpToken: String? get() = superAccessDaemonClient.daemonHttpToken

    fun setSuperAccessActivityListener(listener: (() -> Unit)?) {
        superAccessDaemonClient.onRequestActivity = listener
    }

    fun isPluginEnabledInConfig(loader: PluginLoader) = configManager.config.flags.getOrDefault(loader.hash(), true)!!

    fun setPluginEnabledInConfig(loader: PluginLoader, enabled: Boolean) {
        configManager.config.flags[loader.hash()] = enabled
        configManager.saveToFile()
    }
}
