# Server and Web UI (`VisionBenchServer`)

## Purpose and scope

`VisionBenchServer` provides a headless, network-accessible runtime for VisionBench. Instead of launching a Swing window, it exposes the core simulator engine over HTTP REST, WebSocket, MJPEG (`cscore`), and optional NetworkTables 4, paired with a SvelteKit web interface.

The main files live in:

- `VisionBenchServer/src/main/java/com/github/serivesmejia/eocvsim/server/ServerMain.kt`
- `VisionBenchServer/src/main/java/com/github/serivesmejia/eocvsim/server/VisionBenchServer.kt`
- `VisionBenchServer/src/main/java/com/github/serivesmejia/eocvsim/server/ServerMatPoster.kt`
- `VisionBenchServer/src/main/java/com/github/serivesmejia/eocvsim/server/NetworkTablesBridge.kt`
- `VisionBenchServer/src/main/java/com/github/serivesmejia/eocvsim/server/routes/` (`PipelineRoutes.kt`, `SourceRoutes.kt`, `TunerRoutes.kt`, `ConfigRoutes.kt`, `WorkspaceRoutes.kt`, `EditorRoutes.kt`, `PluginProxyRoutes.kt`, `StreamRoutes.kt`, `ServerRoutes.kt`)
- `VisionBenchServer/src/main/java/com/github/serivesmejia/eocvsim/server/editor/` (`EcjDiagnosticsRunner.kt`, `JavaCompletionProvider.kt`, `ClasspathClassIndex.kt`, `JavaSourceContext.kt`)
- `VisionBenchServer/webapp/` (SvelteKit 5, Tailwind CSS, TypeScript, Vite)

## Startup and Koin wiring

`ServerMain.kt` sets `java.awt.headless = "true"` and parses CLI options with Picocli (`--port` default `5800`, `--mjpeg-port` default `1181`, `--nt-team`, `--nt-server`, `--no-overlay`, `--workspace`, `--pipeline`, `--source`).

Koin is started with:

- `eocvSimEngineModule` (core runtime)
- `eocvSimHeadlessModule` (`OffscreenSkiaOpenCvViewport`, headless crash/plugin/startup hooks)
- `EOCVSim.Parameters` and the `VisionBenchServer` instance

`VisionBenchServer.start()` launches an embedded Javalin server (with CORS enabled and optional static `/web` assets), registers all `ServerRoutes`, attaches WebSocket clients, and subscribes to engine events (`onInitFinished`, pipeline/source/tuner updates).

## HTTP routes and Java editor backend

Beyond pipeline, source, tuner, config, and stream control, `VisionBenchServer` provides:

- **Workspace & project management (`WorkspaceRoutes.kt`)**: project listing, switching, creation from templates, `.zip` import/export, workspace config schema editing, declarative `WorkspaceActionDescriptor` execution, and source recovery items.
- **ECJ-powered Java editor (`EditorRoutes.kt`, `editor/`)**: reads/writes sandboxed workspace files, runs incremental Eclipse Compiler (`EcjDiagnosticsRunner`) diagnostics and quick fixes, and serves classpath-aware Java completions (`JavaCompletionProvider`, `ClasspathClassIndex`).
- **Plugin HTTP/WS proxy (`PluginProxyRoutes.kt`)**: proxies plugin-hosted web apps and WebSockets under `/plugin/<plugin>/<id>/` on the same server port.

## SvelteKit webapp (`webapp/`)

The frontend (`src/routes/+page.svelte` and `src/lib/components/`) supports **Stream**, **Split** (resizable), and **Code** view modes:

- **`PipelinePanel.svelte`**: collapsible accordion selectors for Input Source and Pipelines, live search (pre-filled without filtering until edited), `pipelineDisambiguation.ts` for colliding pipeline names with full-path hover tooltips, `+ New` workspace action menu, and `PipelineControl` lock banners.
- **`TunerPanel.svelte`**: live `@Tunable` variable editing synchronized over WebSocket.
- **`CodeEditorPanel.svelte`**: Java code editor with JetBrains Mono, ECJ diagnostics, autocomplete, quick fixes, and build triggers.
- **`HostedCanvasEditor.svelte` & `InitializingIndicator.svelte`**: embeds plugin-hosted WebGL ImGui canvases (such as VisionGraph `.paperproj` editors) with DPI scaling, dirty tracking, and the delayed `0 o o` / `Initializing` indicator during daemon startup.
- **Modals**: `ProjectsModal` (`.zip` import/export & templates), `WorkspaceConfigEditor`, `CreateSourceModal`, `RecoveryModal`, `SettingsModal`, `WorkspaceActionModal`, and `SuperAccessModal`.

## Video streaming and overlay modes

- `ServerMatPoster` wraps WPILib `cscore` (`CvSource` + `MjpegServer`) on `--mjpeg-port` (default `1181`) to stream live output frames over MJPEG.
- When overlays are enabled, frames are routed through `OffscreenSkiaOpenCvViewport` / `PipelineRenderHook`; with `--no-overlay` (or toggled via `StreamRoutes`), raw pipeline frames can be streamed with minimal overhead.

## NetworkTables integration

`NetworkTablesBridge` optionally connects to an FRC NetworkTables 4 server (`--nt-team` or `--nt-server`, or starts a local NT server when omitted) to publish/synchronize simulator state with robot code or dashboards.
