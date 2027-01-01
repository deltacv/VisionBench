# Plugin Development Mode & Gradle Toolchain

VisionBench provides an integrated development workflow for external plugins (such as VisionGraph) across both Desktop and Server runtimes, without requiring manual JAR copying into `~/.eocvsim/plugins/` or publishing timestamped artifacts to `mavenLocal`.

---

## 1. Runtime Plugin Dev Mode (`--dev-plugin`)

Both `VisionBenchDesktop` (`Main.kt`) and `VisionBenchServer` (`ServerMain.kt`) accept the repeatable `--dev-plugin <path>` CLI option, as well as the `eocvsim.devPlugins` Java system property (entries separated by `File.pathSeparator`).

### Resolution & Precedence

1. `EOCVSim.Parameters.resolveDevPlugins(cliPaths)` combines CLI paths and `eocvsim.devPlugins`, deduplicates them, resolves relative paths against `user.dir`, and validates that each target exists and is a file.
2. `PluginManager.init()` loads plugins in strict precedence order:
   1. **`parameters.devPlugins`** — loaded first from the explicit file paths.
   2. **`PLUGIN_FOLDER` (`~/.eocvsim/plugins/*.jar`)** — any JAR whose hash or `(name, author)` matches a loaded dev plugin is skipped (`overridden by dev plugin`).
   3. **`embedded_plugins/`** — any embedded plugin matching an already-loaded hash or `(name, author)` is skipped.

This guarantees that development builds always override both installed and embedded copies of the same plugin without modifying `~/.eocvsim/plugins/` or weakening `SuperAccess` / signature verification.

---

## 2. Gradle Plugin (`org.deltacv.visionbench.gradleplugin`)

The `:VisionBenchGradlePlugin` subproject publishes `org.deltacv.visionbench.gradleplugin`, which exposes the `visionBench` DSL for plugin repositories.

### Basic Usage

```groovy
plugins {
    id 'org.jetbrains.kotlin.jvm'
    id 'com.gradleup.shadow'
    id 'org.deltacv.visionbench.gradleplugin'
}

visionBench {
    version = eocvsim_version
    pluginJar tasks.named('shadowJar')

    // Optional runner overrides:
    // workspace = file('path/to/workspace')
    // initialPipeline = 'MyPipeline'
    // serverPort = 5800
    // mjpegPort = 1181

    signing {
        authority = 'deltacv'
    }
}

dependencies {
    // One-liner: adds common + vision (non-transitive by default)
    compileOnly visionBench.deps.all()

    // Or granular per-module helpers:
    // compileOnly(visionBench.deps.common()) { transitive = false }
    // compileOnly(visionBench.deps.vision()) { transitive = false }
}
```

### Dependency Helpers (`visionBench.deps`)

All helpers default to `visionBench.version` and optionally accept an explicit version string:

| Helper | Coordinate | Notes |
| --- | --- | --- |
| `visionBench.deps.all(ver?, transitive = false)` | `common` + `vision` | Returns `List<Dependency>`, non-transitive by default |
| `visionBench.deps.common(ver?)` | `org.deltacv.visionbench:common:<ver>` | Core plugin APIs |
| `visionBench.deps.vision(ver?)` | `org.deltacv.visionbench:vision:<ver>` | FTC / OpenCV compatibility layer |
| `visionBench.deps.core(ver?)` | `org.deltacv.VisionBench:VisionBenchCore:<ver>` | Simulator core |
| `visionBench.deps.desktop(ver?)` | `org.deltacv.VisionBench:VisionBenchDesktop:<ver>` | Desktop runner |
| `visionBench.deps.server(ver?)` | `org.deltacv.VisionBench:VisionBenchServer:<ver>` | Server runner |

### Generated Tasks (group `visionbench`)

- **`runVisionBenchDesktop`**: builds `visionBench.pluginJar` (e.g. `shadowJar`) and runs `com.github.serivesmejia.eocvsim.Main --dev-plugin <jar>`.
- **`runVisionBenchServer`**: builds `visionBench.pluginJar` and runs `com.github.serivesmejia.eocvsim.server.ServerMain --dev-plugin <jar> --port <serverPort> --mjpeg-port <mjpegPort>`.
- **`signPlugin`**: runs `org.deltacv.eocvsim.plugin.security.PluginSigningTool` against `visionBench.pluginJar` using an internal `visionBenchSigningTool` configuration (`common`).

### Signing Key Resolution

`signPlugin` only executes when both `visionBench.signing.authority` and a signing key are present. The key is resolved in order:

1. `visionBench.signing.key` (explicit DSL property)
2. Environment variable `VISIONBENCH_PLUGIN_SIGNING_KEY`
3. Gradle property `visionbench.pluginSigningKey` (natively supports `~/.gradle/gradle.properties`, project `gradle.properties`, and `-Pvisionbench.pluginSigningKey=...`)
4. Legacy fallback: env `PLUGINSIGNING_PRIVATE` or Gradle property `pluginSigningPrivate`

When `hookMavenPublish` is `true` (default) and `signing.authority` is set, `generateMetadataFileForMavenPublication` automatically depends on `signPlugin`.

---

## 3. Local Composite Build Setup (`includeBuild`)

In a plugin repository's `settings.gradle` (such as `VisionGraph`), detect a sibling `VisionBench` checkout so Gradle compiles against local VisionBench sources in both CLI and IDE, while falling back to Maven in standalone/CI builds:

```groovy
def usePublished = providers.gradleProperty('usePublishedVisionBench').orNull?.toBoolean() ?: false
def customDir = providers.gradleProperty('visionBenchDir').orNull
def visionBenchDir = [customDir, '../VisionBench', '../EOCV-Sim']
    .findAll { it != null }
    .collect { file(it) }
    .find { it.exists() }

pluginManagement {
    // repositories...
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
