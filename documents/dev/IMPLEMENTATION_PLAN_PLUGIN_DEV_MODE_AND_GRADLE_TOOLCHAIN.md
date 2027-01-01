# Implementation Plan: VisionBench Plugin Dev Mode & Gradle Toolchain

## 1. Objetivo y Alcance

Eliminar la fricción manual en el ciclo de desarrollo de plugins externos de **VisionBench** (empezando por **VisionGraph**):

1. **Runtime (`VisionBench`):** Introducir un **Plugin Dev Mode** oficial en `VisionBenchDesktop` y `VisionBenchServer` mediante `--dev-plugin <jar>` para cargar plugins en desarrollo directamente desde su ruta de build, con prioridad sobre `~/.eocvsim/plugins/` y `embedded_plugins/`, sin copiar ni borrar JARs manualmente.
2. **Gradle Toolchain (`VisionBenchGradlePlugin`):** Exponer un plugin de Gradle desde `VisionBench` (`org.deltacv.visionbench.gradleplugin`) con una DSL idiomática (`visionBench { ... }` y `visionBench.deps.*`) que permita a cualquier repositorio de plugin (ej. `VisionGraph`) declarar dependencias de forma limpia y ejecutar VisionBench en modo **Desktop** o **Server** con su último `shadowJar` en un solo comando/botón.
3. **Resolución local automática (Composite Build):** Permitir que `VisionGraph` compile y ejecute contra el código fuente local de `VisionBench` mediante `includeBuild` cuando el repo hermano (`../VisionBench` o `../EOCV-Sim`) exista en disco, sin publicar a `mavenLocal()` ni modificar versiones con timestamps.

---

## 2. Principios de Diseño

- **Desacoplamiento:** `VisionBench` no conoce rutas ni nombres de `VisionGraph`. Todo el acoplamiento ocurre del lado del consumidor (`VisionGraph`) usando el toolchain estándar de `VisionBench`.
- **Paridad Desktop / Server:** El mismo mecanismo `--dev-plugin` funciona tanto para `Main` (`VisionBenchDesktop`) como para `ServerMain` (`VisionBenchServer`), usando `EOCVSim.Parameters` y `PluginManager`.
- **Seguridad intacta:** `--dev-plugin` no desactiva `SuperAccess` ni la verificación de firmas; simplemente evita tener que copiar el JAR sin firmar a `~/.eocvsim/plugins/` y evita colisiones con versiones embebidas o previas del mismo plugin.
- **Zero-config en CI:** Si `../VisionBench` (o `../EOCV-Sim`) no existe al lado, `VisionGraph` resuelve las dependencias y el plugin Gradle desde Maven normalmente.

---

## 3. Parte A — Plugin Dev Mode en `VisionBench` Runtime

### A.1 `EOCVSim.Parameters` (`VisionBenchCore`)
Archivo: `VisionBenchCore/src/main/java/com/github/serivesmejia/eocvsim/EOCVSim.kt`

Agregar campo a `EOCVSim.Parameters`:
```kotlin
/**
 * Explicit plugin JARs passed via CLI/dev-mode.
 * Loaded before plugins in PLUGIN_FOLDER and embedded_plugins, overriding
 * any duplicate (same name+author or hash) from those sources.
 */
var devPlugins: List<File> = emptyList()
```

### A.2 CLI en `VisionBenchDesktop` y `VisionBenchServer`
Archivos:
- `VisionBenchDesktop/src/main/java/com/github/serivesmejia/eocvsim/Main.kt` (`EOCVSimCommandInterface`)
- `VisionBenchServer/src/main/java/com/github/serivesmejia/eocvsim/server/ServerMain.kt` (`VisionBenchServerCommand`)

Agregar opción picocli repetible en ambos entrypoints:
```kotlin
@CommandLine.Option(
    names = ["--dev-plugin"],
    description = ["Loads a plugin JAR directly in dev mode, overriding installed/embedded copies of the same plugin (repeatable)"]
)
@JvmField // (en Main.kt)
var devPluginPaths: List<String> = emptyList()
```
Además, soportar opcionalmente la system property `eocvsim.devPlugins` (separada por `File.pathSeparator`) combinada con `--dev-plugin`, validando que cada archivo exista y sea `.jar` (o fallando con error claro en `stderr` y `exitProcess(1)` si una ruta pasada explícitamente no existe).

Asignar a `parameters.devPlugins`:
```kotlin
parameters.devPlugins = resolveDevPlugins(devPluginPaths)
```
*(Extraer `resolveDevPlugins(...)` a un helper compartido en `VisionBenchCore`, ej. en `EOCVSim.Parameters` o `PluginManager`, para no duplicar validación entre `Main.kt` y `ServerMain.kt`.)*

### A.3 Prioridad y deduplicación en `PluginManager` (`VisionBenchCore`)
Archivo: `VisionBenchCore/src/main/java/org/deltacv/eocvsim/plugin/loader/PluginManager.kt`

1. Inyectar `parameters` igual que `PipelineManager` y `WorkspaceManager`:
   ```kotlin
   private val parameters: EOCVSim.Parameters by inject()
   ```
2. En `PluginManager.init()`, cargar en orden estricto de prioridad:
   - **Paso 1 — `parameters.devPlugins`:**
     - Para cada `devFile`, crear `FilePluginLoaderImpl(pluginFile = devFile, pluginSource = PluginSource.FILE, ...)`, llamar `loader.fetchInfoFromToml()`, agregar a `_loaders` y registrar `(name.lowercase(), author.lowercase())` y `hash` en un set `overriddenPlugins`.
     - Loguear claramente: `Loading dev plugin '${loader.pluginInfo.nameWithVersionAndAuthor}' from ${devFile.absolutePath}`.
   - **Paso 2 — `PLUGIN_FOLDER` (`~/.eocvsim/plugins/*.jar`):**
     - Antes de agregar el `FilePluginLoaderImpl` a `_loaders`, llamar `fetchInfoFromToml()` y verificar si coincide con `overriddenPlugins` (mismo `hash` o mismo `(name, author)` case-insensitive).
     - Si coincide, omitir con log: `Skipped loading '${loader.pluginInfo.nameWithVersionAndAuthor}' from plugins folder, overridden by dev plugin`.
   - **Paso 3 — `embedded_plugins`:**
     - Misma lógica existente (`alreadyLoaded` contra `_loaders`, que ahora ya incluye los dev plugins), de modo que `VisionGraphPlugin` embebido también se omite automáticamente.

### A.4 Natives en `VisionBenchDesktop` para consumidores externos
Archivo: `VisionBenchDesktop/build.gradle`

`VisionBenchServer/build.gradle` ya incluye:
```groovy
runtimeOnly files(project(':VisionBenchCore').tasks.named('assembleNativeResourcesMain'))
```
Agregar la misma línea a `VisionBenchDesktop/build.gradle` dentro de `dependencies { ... }` (o verificar que `VisionBenchDesktop` ya resuelva natives al usarse como dependencia runtime desde un `JavaExec` externo como el del Gradle plugin).

---

## 4. Parte B — Gradle Plugin (`:VisionBenchGradlePlugin`)

### B.1 Nuevo subproyecto en `VisionBench`
Archivo: `settings.gradle`
```groovy
include 'VisionBenchGradlePlugin'
```
Archivo: `VisionBenchGradlePlugin/build.gradle`
```groovy
plugins {
    id 'org.jetbrains.kotlin.jvm'
    id 'java-gradle-plugin'
    id 'com.vanniktech.maven.publish'
}

gradlePlugin {
    plugins {
        visionBenchPlugin {
            id = 'org.deltacv.visionbench.gradleplugin'
            implementationClass = 'org.deltacv.visionbench.gradle.VisionBenchPlugin'
        }
    }
}
```
*(No requiere dependencias pesadas de `VisionBench`; solo `gradleApi()` y Kotlin stdlib.)*

### B.2 DSL `visionBench` y `visionBench.deps`
Extensión registrada como `visionBench` en el proyecto del plugin (`VisionBenchPlugin`):
```kotlin
abstract class VisionBenchExtension @Inject constructor(objects: ObjectFactory) {
    /** Versión de VisionBench a usar en deps y runners (cuando no hay composite build). */
    abstract val version: Property<String>

    /** JAR del plugin en desarrollo (ej. tasks.named('shadowJar')). */
    abstract val pluginJar: RegularFileProperty

    /** Workspace opcional (-w / --workspace). */
    abstract val workspace: DirectoryProperty

    /** Pipeline inicial opcional (--pipeline). */
    abstract val initialPipeline: Property<String>

    /** Puerto HTTP/WS para runVisionBenchServer (default 5800). */
    val serverPort: Property<Int> = objects.property(Int::class.java).convention(5800)

    /** Puerto MJPEG para runVisionBenchServer (default 1181). */
    val mjpegPort: Property<Int> = objects.property(Int::class.java).convention(1181)

    /** Plugins dev adicionales opcionales. */
    abstract val extraDevPlugins: ConfigurableFileCollection

    /** Argumentos CLI extra por modo. */
    abstract val desktopArgs: ListProperty<String>
    abstract val serverArgs: ListProperty<String>

    /** Configuración opcional de firmado de plugin (PluginSigningTool). */
    val signing: VisionBenchSigningExtension = objects.newInstance(VisionBenchSigningExtension::class.java)
    fun signing(action: Action<in VisionBenchSigningExtension>) = action.execute(signing)

    /** Helpers explícitos de dependencias estilo WpilibTools, usando `version` por defecto. */
    val deps: VisionBenchDeps = VisionBenchDeps(project, version)
}

abstract class VisionBenchSigningExtension {
    /** Nombre de la autoridad firmante (--authority=...). */
    abstract val authority: Property<String>

    /**
     * Clave privada (--key=...).
     * Orden de resolución nativo en Gradle:
     * 1. `signing.key` explícito en el DSL
     * 2. Env `VISIONBENCH_PLUGIN_SIGNING_KEY` o Gradle property `visionbench.pluginSigningKey`
     *    (soporta nativamente `~/.gradle/gradle.properties`, `<repo>/gradle.properties` y `-P...`)
     * 3. Fallback legacy: env `PLUGINSIGNING_PRIVATE` o Gradle property `pluginSigningPrivate`
     */
    abstract val key: Property<String>

    /** Si es true (default cuando authority está configurada), engancha signPlugin antes de publicar Maven metadata. */
    abstract val hookMavenPublish: Property<Boolean>
}

class VisionBenchDeps(
    private val project: Project,
    private val defaultVersion: Property<String>
) {
    fun common(ver: String? = null): String = "org.deltacv.visionbench:common:${ver ?: defaultVersion.get()}"
    fun vision(ver: String? = null): String = "org.deltacv.visionbench:vision:${ver ?: defaultVersion.get()}"
    fun core(ver: String? = null): String = "org.deltacv.VisionBench:VisionBenchCore:${ver ?: defaultVersion.get()}"
    fun desktop(ver: String? = null): String = "org.deltacv.VisionBench:VisionBenchDesktop:${ver ?: defaultVersion.get()}"
    fun server(ver: String? = null): String = "org.deltacv.VisionBench:VisionBenchServer:${ver ?: defaultVersion.get()}"

    /** Incluye todas las APIs de plugin (common + vision) en una sola llamada (non-transitive por defecto). */
    fun all(ver: String? = null, transitive: Boolean = false): List<Dependency> =
        listOf(common(ver), vision(ver)).map { coord ->
            (project.dependencies.create(coord) as ModuleDependency).apply {
                isTransitive = transitive
            }
        }
}
```
Uso explícito en `dependencies { ... }` (una sola llamada o granular según prefieras):
```groovy
dependencies {
    // Una sola llamada (common + vision, non-transitive por defecto):
    compileOnly visionBench.deps.all()

    // O granular si un plugin necesita elegir módulo a módulo:
    // compileOnly(visionBench.deps.common()) { transitive = false }
    // compileOnly(visionBench.deps.vision()) { transitive = false }
}
```

### B.3 Configuraciones y Tareas generadas
Al aplicar `org.deltacv.visionbench.gradleplugin`, el plugin:
1. Crea tres configuraciones resolubles (lazily con `defaultDependencies`):
   - `visionBenchDesktopRuntime` $\rightarrow$ `visionBench.deps.desktop()`
   - `visionBenchServerRuntime` $\rightarrow$ `visionBench.deps.server()`
   - `visionBenchSigningTool` $\rightarrow$ `visionBench.deps.common()` (para ejecutar `PluginSigningTool` sin que el usuario declare `signingTool`)
   *(Si existe un composite build de `VisionBench`, Gradle sustituye automáticamente estas coordenadas por `:VisionBenchDesktop`, `:VisionBenchServer` y `:Common` locales.)*
2. Registra las tareas `runVisionBenchDesktop`, `runVisionBenchServer` y **`signPlugin`**:
   - **`signPlugin`** (`JavaExec`, grupo `"visionbench"`):
     - `mainClass = "org.deltacv.eocvsim.plugin.security.PluginSigningTool"`
     - `classpath = configurations.named("visionBenchSigningTool").get()`
     - Toma el archivo de `visionBench.pluginJar` (hace `dependsOn` automático a `shadowJar` o la task que provea `pluginJar`).
     - Se habilita únicamente si existe `authority` y una clave resuelta en orden: `signing.key` $\rightarrow$ `VISIONBENCH_PLUGIN_SIGNING_KEY` / `visionbench.pluginSigningKey` (incluyendo `~/.gradle/gradle.properties`) $\rightarrow$ fallback `PLUGINSIGNING_PRIVATE` / `pluginSigningPrivate`.
     - Pasa `--plugin=<jar>`, `--authority=<authority>`, `--key=<key>`.
     - Si `hookMavenPublish` es `true` (default), engancha `generateMetadataFileForMavenPublication` $\rightarrow$ `dependsOn(signPlugin)`.
2. Registra dos tareas `JavaExec` (ambas en grupo `"visionbench"`):
   - **`runVisionBenchDesktop`**:
     - `mainClass = "com.github.serivesmejia.eocvsim.Main"`
     - `classpath = configurations.named("visionBenchDesktopRuntime").get()`
     - `dependsOn(pluginJarProvider)` (si proviene de una task como `shadowJar`)
     - Construye args en `doFirst` / `ArgumentProvider`: `--dev-plugin <pluginJar>`, `--dev-plugin` por cada `extraDevPlugins`, `-w <workspace>` si se definió, `-p <initialPipeline>` si se definió, más `desktopArgs`.
   - **`runVisionBenchServer`**:
     - `mainClass = "com.github.serivesmejia.eocvsim.server.ServerMain"`
     - `classpath = configurations.named("visionBenchServerRuntime").get()`
     - `dependsOn(pluginJarProvider)`
     - Construye args: `--dev-plugin <pluginJar>`, `--port <serverPort>`, `--mjpeg-port <mjpegPort>`, `-w <workspace>` si se definió, `--pipeline <initialPipeline>` si se definió, más `serverArgs`.

---

## 5. Parte C — Integración en `VisionGraph` (`EasyVision`)

### C.1 `settings.gradle` de `VisionGraph`
Resolver automáticamente el repo hermano (`../VisionBench` o `../EOCV-Sim`, con override opcional `-PvisionBenchDir=...` o `-PusePublishedVisionBench=true`):

```groovy
def usePublished = providers.gradleProperty('usePublishedVisionBench').orNull?.toBoolean() ?: false
def customDir = providers.gradleProperty('visionBenchDir').orNull
def visionBenchDir = [customDir, '../VisionBench', '../EOCV-Sim']
    .findAll { it != null }
    .collect { file(it) }
    .find { it.exists() }

pluginManagement {
    // ... repositorios existentes ...
    if (!usePublished && visionBenchDir != null) {
        includeBuild(visionBenchDir)
    }
}

if (!usePublished && visionBenchDir != null) {
    includeBuild(visionBenchDir) {
        dependencySubstitution {
            substitute module('org.deltacv.visionbench:common') using project(':Common')
            substitute module('org.deltacv.visionbench:vision') using project(':FtcVision')
            substitute module('org.deltacv.VisionBench:VisionBenchDesktop') using project(':VisionBenchDesktop')
            substitute module('org.deltacv.VisionBench:VisionBenchServer') using project(':VisionBenchServer')
        }
    }
}
```
> **Nota sobre compatibilidad de `includeBuild`:** Al implementar esto, validar si `org.wpilib.WPILibRepositoriesPlugin` en `VisionBench/build.gradle` funciona dentro de un `includeBuild` desde `VisionGraph` o si requiere que `VisionGraph/settings.gradle` mantenga los repos de WPILib/PhotonVision (ya los tiene en `pluginManagement` y `build.gradle`).

### C.2 `VisionBenchPlugin/build.gradle` en `VisionGraph`
```groovy
plugins {
    // ... plugins existentes ...
    id 'org.deltacv.visionbench.gradleplugin'
}

visionBench {
    version = eocvsim_version
    pluginJar = tasks.named('shadowJar')

    signing {
        authority = 'deltacv'
    }
}

dependencies {
    // ...
    compileOnly visionBench.deps.all()
}
```
Y en `VisionGraph`, ya sea desde IntelliJ (Gradle tool window -> `VisionBenchPlugin` -> `Tasks` -> `visionbench`) o desde terminal:
- `./gradlew :VisionBenchPlugin:runVisionBenchDesktop`
- `./gradlew :VisionBenchPlugin:runVisionBenchServer`

---

## 6. Parte D — Documentación y CI

- **Documentación en `VisionBench` (`documents/`):**
  - Crear guía dedicada (ej. `documents/12-plugin-dev-toolchain.md`, enlazada desde `documents/README.md`) cubriendo:
    1. Uso del runtime `--dev-plugin <jar>` en Desktop y Server (prioridad frente a `~/.eocvsim/plugins/` y `embedded_plugins/`).
    2. Uso del Gradle plugin `org.deltacv.visionbench.gradleplugin` (`visionBench { ... }`, `visionBench.deps.all()` y helpers granulares, `runVisionBenchDesktop`, `runVisionBenchServer`).
    3. Configuración de `signing { authority = ... }` usando `~/.gradle/gradle.properties` (`visionbench.pluginSigningKey`) en local y `VISIONBENCH_PLUGIN_SIGNING_KEY` en CI.
    4. Setup de composite build (`includeBuild`) en repositorios de plugins como `VisionGraph`.
- **CI (opcional/recomendado tras publicar el Gradle plugin):**
  - Actualizar workflows de GitHub Actions que firman plugins para usar `VISIONBENCH_PLUGIN_SIGNING_KEY` (manteniendo `PLUGINSIGNING_PRIVATE` como fallback durante la transición).

---

## 7. Orden de Implementación y Verificación

1. **Runtime (`EOCV-Sim`):**
   - Editar `EOCVSim.kt`, `Main.kt`, `ServerMain.kt`, `PluginManager.kt` y `VisionBenchDesktop/build.gradle`.
   - Agregar test unitario en `VisionBenchCore` verificando que `PluginManager` cargue `devPlugins` primero y omita duplicados de `PLUGIN_FOLDER` / `embedded_plugins` (por `hash` y por `(name, author)`).
   - Ejecutar `:VisionBenchCore:test :VisionBenchServer:test :VisionBenchDesktop:compileKotlin`.
2. **Gradle Plugin (`EOCV-Sim`):**
   - Crear `:VisionBenchGradlePlugin` y registrarlo en `settings.gradle`.
   - Verificar compilación del plugin con `:VisionBenchGradlePlugin:check`.
3. **Integración (`VisionGraph`):**
   - Configurar `settings.gradle` y `VisionBenchPlugin/build.gradle`.
   - Ejecutar desde `VisionGraph`:
     - `:VisionBenchPlugin:runVisionBenchDesktop` $\rightarrow$ comprobar en logs que carga `VisionGraph` desde `VisionBenchPlugin/build/libs/...` y omite el `embedded_plugins/VisionGraphPlugin-2027.0.0.jar`.
     - `:VisionBenchPlugin:runVisionBenchServer` $\rightarrow$ comprobar en logs que arranca Javalin/MJPEG con el plugin de desarrollo cargado y sin `UnsatisfiedLinkError`.
4. **Rename de carpetas (manual por el usuario):**
   - Cerrar procesos Java/Gradle daemons (`./gradlew --stop`), renombrar `EOCV-Sim` $\rightarrow$ `VisionBench` y `EasyVision` $\rightarrow$ `VisionGraph`. El `includeBuild` seguirá funcionando sin cambios porque busca `../VisionBench` primero.
