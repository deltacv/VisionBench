/*
 * Copyright (c) 2027 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.deltacv.visionbench.gradle

import org.gradle.api.Action
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.Dependency
import org.gradle.api.artifacts.ModuleDependency
import org.gradle.api.artifacts.repositories.MavenArtifactRepository
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.model.ObjectFactory
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.TaskProvider
import org.gradle.api.tasks.bundling.AbstractArchiveTask
import org.gradle.process.CommandLineArgumentProvider
import java.io.File
import javax.inject.Inject

/**
 * Gradle plugin for VisionBench plugin projects.
 * Provides dependency helpers (`visionBench.deps`), plugin signing (`signPlugin`),
 * and Desktop/Server dev runners (`runVisionBenchDesktop`, `runVisionBenchServer`).
 */
class VisionBenchPlugin : Plugin<Project> {

    override fun apply(project: Project) {
        val extraRepos = listOf(
            "WPILib2027" to "https://frcmaven.wpi.edu/artifactory/release-2027",
            "PhotonVisionReleases" to "https://maven.photonvision.org/releases"
        )
        for ((repoName, repoUrl) in extraRepos) {
            if (project.repositories.none {
                    it is MavenArtifactRepository && it.url.toString().startsWith(repoUrl)
                }
            ) {
                project.repositories.maven { repo ->
                    repo.name = repoName
                    repo.url = project.uri(repoUrl)
                }
            }
        }

        val ext = project.extensions.create(
            "visionBench",
            VisionBenchExtension::class.java,
            project,
            project.objects
        )

        val desktopRuntime = project.configurations.create("visionBenchDesktopRuntime") { cfg ->
            cfg.isCanBeConsumed = false
            cfg.isCanBeResolved = true
            cfg.defaultDependencies { deps ->
                deps.add(project.dependencies.create(ext.deps.desktop()))
            }
        }

        val serverRuntime = project.configurations.create("visionBenchServerRuntime") { cfg ->
            cfg.isCanBeConsumed = false
            cfg.isCanBeResolved = true
            cfg.defaultDependencies { deps ->
                deps.add(project.dependencies.create(ext.deps.server()))
            }
        }

        val signingToolConfig = project.configurations.create("visionBenchSigningTool") { cfg ->
            cfg.isCanBeConsumed = false
            cfg.isCanBeResolved = true
            cfg.defaultDependencies { deps ->
                deps.add(project.dependencies.create(ext.deps.common()))
            }
        }

        registerRunnerTask(
            project = project,
            name = "runVisionBenchDesktop",
            description = "Runs VisionBench Desktop with the development plugin loaded via --dev-plugin.",
            mainClassName = "com.github.serivesmejia.eocvsim.Main",
            runtimeConfig = desktopRuntime,
            ext = ext,
            isServer = false
        )

        registerRunnerTask(
            project = project,
            name = "runVisionBenchServer",
            description = "Runs VisionBench Server with the development plugin loaded via --dev-plugin.",
            mainClassName = "com.github.serivesmejia.eocvsim.server.ServerMain",
            runtimeConfig = serverRuntime,
            ext = ext,
            isServer = true
        )

        registerSigningTask(project, ext, signingToolConfig)
    }

    private fun registerRunnerTask(
        project: Project,
        name: String,
        description: String,
        mainClassName: String,
        runtimeConfig: org.gradle.api.artifacts.Configuration,
        ext: VisionBenchExtension,
        isServer: Boolean
    ) {
        project.tasks.register(name, JavaExec::class.java) { task ->
            task.group = "visionbench"
            task.description = description
            task.mainClass.set(mainClassName)
            task.classpath = runtimeConfig

            // Depend on whatever produces pluginJar (e.g., shadowJar) and any extraDevPlugins files.
            task.inputs.file(ext.pluginJar)
            task.inputs.files(ext.extraDevPlugins)

            task.argumentProviders.add(CommandLineArgumentProvider {
                buildList {
                    val jarFile = ext.pluginJar.orNull?.asFile
                        ?: error("visionBench.pluginJar must be configured before running $name")
                    add("--dev-plugin")
                    add(jarFile.absolutePath)

                    for (extra in ext.extraDevPlugins.files) {
                        add("--dev-plugin")
                        add(extra.absolutePath)
                    }

                    ext.workspace.orNull?.asFile?.let { ws ->
                        add("-w")
                        add(ws.absolutePath)
                    }

                    ext.initialPipeline.orNull?.takeIf { it.isNotBlank() }?.let { pipe ->
                        add(if (isServer) "--pipeline" else "-p")
                        add(pipe)
                    }

                    if (isServer) {
                        add("--port")
                        add(ext.serverPort.get().toString())
                        add("--mjpeg-port")
                        add(ext.mjpegPort.get().toString())
                        addAll(ext.serverArgs.getOrElse(emptyList()))
                    } else {
                        addAll(ext.desktopArgs.getOrElse(emptyList()))
                    }
                }
            })
        }
    }

    private fun registerSigningTask(
        project: Project,
        ext: VisionBenchExtension,
        signingToolConfig: org.gradle.api.artifacts.Configuration
    ) {
        val resolvedKeyProvider: Provider<String> = ext.signing.key
            .orElse(project.providers.environmentVariable("VISIONBENCH_PLUGIN_SIGNING_KEY"))
            .orElse(project.providers.gradleProperty("visionbench.pluginSigningKey"))
            .orElse(project.providers.environmentVariable("PLUGINSIGNING_PRIVATE"))
            .orElse(project.providers.gradleProperty("pluginSigningPrivate"))

        val signTask = project.tasks.register("signPlugin", JavaExec::class.java) { task ->
            task.group = "visionbench"
            task.description = "Signs the VisionBench plugin JAR using PluginSigningTool."
            task.mainClass.set("org.deltacv.eocvsim.plugin.security.PluginSigningTool")
            task.classpath = signingToolConfig
            task.inputs.file(ext.pluginJar)

            task.onlyIf {
                val hasAuthority = !ext.signing.authority.orNull.isNullOrBlank()
                val hasKey = !resolvedKeyProvider.orNull.isNullOrBlank()
                hasAuthority && hasKey
            }

            task.doFirst {
                val jarFile: File = ext.pluginJar.orNull?.asFile
                    ?: error("visionBench.pluginJar must be configured to run signPlugin")
                val authority = ext.signing.authority.orNull?.takeIf { it.isNotBlank() }
                    ?: error("visionBench.signing.authority must be configured to run signPlugin")
                val key = resolvedKeyProvider.orNull?.takeIf { it.isNotBlank() }
                    ?: error("No signing key found (set visionBench.signing.key, VISIONBENCH_PLUGIN_SIGNING_KEY, or visionbench.pluginSigningKey)")

                task.args = listOf(
                    "--plugin=${jarFile.absolutePath}",
                    "--authority=$authority",
                    "--key=$key"
                )
            }
        }

        project.tasks.configureEach { task ->
            if (task.name == "generateMetadataFileForMavenPublication" &&
                ext.signing.hookMavenPublish.getOrElse(true) &&
                !ext.signing.authority.orNull.isNullOrBlank()
            ) {
                task.dependsOn(signTask)
            }
        }
    }
}

abstract class VisionBenchExtension @Inject constructor(
    project: Project,
    objects: ObjectFactory
) {
    /** Default VisionBench version used by `deps` and the desktop/server runners. */
    abstract val version: Property<String>

    /** Plugin JAR produced by this project (e.g. `pluginJar(tasks.named('shadowJar'))`). */
    abstract val pluginJar: RegularFileProperty

    fun pluginJar(taskProvider: TaskProvider<out AbstractArchiveTask>) {
        pluginJar.set(taskProvider.flatMap { it.archiveFile })
    }

    fun pluginJar(task: AbstractArchiveTask) {
        pluginJar.set(task.archiveFile)
    }

    /** Optional workspace directory passed via `-w` / `--workspace`. */
    abstract val workspace: DirectoryProperty

    /** Optional initial pipeline name passed via `-p` / `--pipeline`. */
    abstract val initialPipeline: Property<String>

    /** HTTP/WebSocket port for `runVisionBenchServer` (default: 5800). */
    val serverPort: Property<Int> = objects.property(Int::class.java).convention(5800)

    /** MJPEG port for `runVisionBenchServer` (default: 1181). */
    val mjpegPort: Property<Int> = objects.property(Int::class.java).convention(1181)

    /** Additional dev plugin JARs passed via extra `--dev-plugin` flags. */
    abstract val extraDevPlugins: ConfigurableFileCollection

    /** Extra CLI arguments forwarded to `runVisionBenchDesktop`. */
    abstract val desktopArgs: ListProperty<String>

    /** Extra CLI arguments forwarded to `runVisionBenchServer`. */
    abstract val serverArgs: ListProperty<String>

    /** Optional plugin signing configuration (`PluginSigningTool`). */
    val signing: VisionBenchSigningExtension = objects.newInstance(VisionBenchSigningExtension::class.java)

    fun signing(action: Action<in VisionBenchSigningExtension>) {
        action.execute(signing)
    }

    /** Explicit dependency coordinate helpers (WpilibTools-style), defaulting to `visionBench.version`. */
    val deps: VisionBenchDeps = VisionBenchDeps(project, version)
}

abstract class VisionBenchSigningExtension {
    /** Signing authority name passed as `--authority=...`. */
    abstract val authority: Property<String>

    /**
     * Optional explicit private key (`--key=...`).
     * Defaults to `VISIONBENCH_PLUGIN_SIGNING_KEY` env / `visionbench.pluginSigningKey` property,
     * with legacy fallback to `PLUGINSIGNING_PRIVATE` / `pluginSigningPrivate`.
     */
    abstract val key: Property<String>

    /** Whether `generateMetadataFileForMavenPublication` should depend on `signPlugin` (default: true). */
    abstract val hookMavenPublish: Property<Boolean>
}

class VisionBenchDeps(
    private val project: Project,
    private val defaultVersion: Property<String>
) {
    private fun resolveVersion(ver: String?): String =
        ver ?: defaultVersion.orNull ?: error("visionBench.version must be set or an explicit version passed to visionBench.deps")

    @JvmOverloads
    fun common(ver: String? = null): String = "org.deltacv.visionbench:common:${resolveVersion(ver)}"

    @JvmOverloads
    fun vision(ver: String? = null): String = "org.deltacv.visionbench:vision:${resolveVersion(ver)}"

    @JvmOverloads
    fun core(ver: String? = null): String = "org.deltacv.VisionBench:VisionBenchCore:${resolveVersion(ver)}"

    @JvmOverloads
    fun desktop(ver: String? = null): String = "org.deltacv.VisionBench:VisionBenchDesktop:${resolveVersion(ver)}"

    @JvmOverloads
    fun server(ver: String? = null): String = "org.deltacv.VisionBench:VisionBenchServer:${resolveVersion(ver)}"

    /**
     * Includes all plugin API dependencies (`common` + `vision`) in a single call.
     * Non-transitive by default so the plugin shadowJar does not bundle host dependencies.
     */
    @JvmOverloads
    fun all(ver: String? = null, transitive: Boolean = false): List<Dependency> =
        listOf(common(ver), vision(ver)).map { coord ->
            (project.dependencies.create(coord) as ModuleDependency).apply {
                isTransitive = transitive
            }
        }
}
