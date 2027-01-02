# VisionBench (EOCV-Sim) Architecture Documentation

This directory contains subsystem guides for the project’s major runtime areas. The codebase is a multi-module Java/Kotlin application built around a headless OpenCV pipeline engine (`VisionBenchCore`), a desktop Swing UI (`VisionBenchDesktop`), an embedded Javalin + SvelteKit web server (`VisionBenchServer`), a workspace-based development flow, and a plugin/security extension layer.

## Repository structure

- `VisionBenchCore/` — core simulator engine, configuration, input sources, workspaces, live tuning, plugins, and pipeline runtime
- `VisionBenchDesktop/` — desktop Swing application (`Main.kt`, `Visualizer`, themes, dialogs, and embedded VisionGraph plugin)
- `VisionBenchServer/` — headless Javalin HTTP/WebSocket + MJPEG server (`ServerMain.kt`) and SvelteKit frontend (`webapp/`)
- `VisionBenchGradlePlugin/` — Gradle plugin (`org.deltacv.visionbench.gradleplugin`) with dependency helpers, signing, and Desktop/Server dev runners
- `Common/` — shared orchestration (`Orchestrator`, `OrchestrableSubsystemBase`), `EventHandler`, statistics, and utility libraries
- `FtcVision/` — OpenCV rendering (`SwingOpenCvViewport`, `OffscreenSkiaOpenCvViewport`) and EasyOpenCV/FTC compatibility layer
- `TeamCode/` — sample FTC-style pipeline code and examples
- `doc/` — additional project documentation and reference material

## Documentation map

- [01-overview-and-architecture.md](./01-overview-and-architecture.md) — project structure, lifecycle, and module responsibilities
- [02-main-eocvsim.md](./02-main-eocvsim.md) — bootstrap flow and central runtime orchestration
- [03-config-and-settings.md](./03-config-and-settings.md) — config model and user settings flow
- [04-gui-and-visualizer.md](./04-gui-and-visualizer.md) — Swing UI, collapsible selectors, embedded Skiko canvas editor tabs, and viewport host
- [05-pipeline-runtime.md](./05-pipeline-runtime.md) — active pipeline lifecycle, execution, timeouts, control leases, and contextual actions
- [06-input-sources.md](./06-input-sources.md) — images, cameras, source acquisition, and source recovery
- [07-workspaces.md](./07-workspaces.md) — sandboxed project folders, `.zip` import/export, compiler integration, and plugin editors
- [08-plugins-and-superaccess.md](./08-plugins-and-superaccess.md) — plugin loading, UI-agnostic plugin APIs, `RuntimeMode`, and SuperAccess security
- [09-vision-and-common-libraries.md](./09-vision-and-common-libraries.md) — rendering layer and foundational shared libraries
- [10-runtime-utilities.md](./10-runtime-utilities.md) — event handling, lifecycle orchestration, and shared runtime infrastructure
- [11-tunable-fields.md](./11-tunable-fields.md) — live pipeline tuning, reflection-driven field discovery, and the runtime editor system
- [12-server-and-webapp.md](./12-server-and-webapp.md) — headless Javalin REST/WebSocket server, ECJ Java editor, MJPEG streaming, plugin proxy, and SvelteKit webapp
- [13-plugin-dev-toolchain.md](./13-plugin-dev-toolchain.md) — `--dev-plugin` runtime mode, `org.deltacv.visionbench.gradleplugin` Gradle DSL, signing, and composite builds

## Development & future plans (`dev/`)

- [IMPLEMENTATION_PLAN_PLUGIN_DEV_MODE_AND_GRADLE_TOOLCHAIN.md](./dev/IMPLEMENTATION_PLAN_PLUGIN_DEV_MODE_AND_GRADLE_TOOLCHAIN.md) — `--dev-plugin` mode and Gradle plugin toolchain
- [IMPLEMENTATION_PLAN_SWING_EMBEDDED_EDITOR_TABS.md](./dev/IMPLEMENTATION_PLAN_SWING_EMBEDDED_EDITOR_TABS.md) — Swing embedded Skiko canvas editor tabs
- [IMPLEMENTATION_PLAN_SBOM.md](./dev/IMPLEMENTATION_PLAN_SBOM.md) — SBOM generation plan
- [IMPLEMENTATION_PLAN_MCP_SERVER.md](./dev/IMPLEMENTATION_PLAN_MCP_SERVER.md) — future MCP server integration for AI control over VisionBench, Java code, and VisionGraph

## Core execution path

The runtime follows a consistent application flow:

1. `Main.kt` (`VisionBenchDesktop`) or `ServerMain.kt` (`VisionBenchServer`) launches the process.
2. Koin creates the dependency graph from `eocvSimEngineModule` (`EngineModule.kt`) combined with either `eocvSimDesktopModule` (`DesktopModule.kt`) or `eocvSimHeadlessModule`.
3. `EOCVSim.start()` orchestrates the app lifecycle in phases via `Orchestrator`.
4. Config is initialized and loaded from disk.
5. The GUI is built and the viewport is prepared.
6. Input sources and default workspaces are selected and initialized.
7. The active pipeline is chosen and run against frames from the source.
8. The output is rendered and statistics are displayed.
9. Plugins and file watching continue to operate during runtime.

This architecture intentionally separates the “runtime engine” from the “desktop experience,” while still making them work together as one application.

## Reading guide

If you are new to the codebase, a practical reading order is:

- `01-overview-and-architecture.md`
- `02-main-eocvsim.md`
- `03-config-and-settings.md`
- `05-pipeline-runtime.md`
- `06-input-sources.md`
- `04-gui-and-visualizer.md`
- `07-workspaces.md`
- `08-plugins-and-superaccess.md`
- `09-vision-and-common-libraries.md`
- `10-runtime-utilities.md`
- `11-tunable-fields.md`
- `12-server-and-webapp.md`

This order moves from overall architecture to runtime behavior and then to subsystems that depend on that runtime.
