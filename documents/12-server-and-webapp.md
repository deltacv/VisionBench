# Server and Web UI (`VisionBenchServer`)

## Purpose and scope

`VisionBenchServer` provides a headless, network-accessible runtime for VisionBench. Instead of launching a Swing window, it exposes the core simulator engine over HTTP REST, WebSocket, MJPEG (`cscore`), and optional NetworkTables 4, paired with a SvelteKit web interface.

The main files live in:

- `VisionBenchServer/src/main/java/com/github/serivesmejia/eocvsim/server/ServerMain.kt`
- `VisionBenchServer/src/main/java/com/github/serivesmejia/eocvsim/server/VisionBenchServer.kt`
- `VisionBenchServer/src/main/java/com/github/serivesmejia/eocvsim/server/ServerMatPoster.kt`
- `VisionBenchServer/src/main/java/com/github/serivesmejia/eocvsim/server/NetworkTablesBridge.kt`
- `VisionBenchServer/src/main/java/com/github/serivesmejia/eocvsim/server/routes/` (`PipelineRoutes.kt`, `SourceRoutes.kt`, `TunerRoutes.kt`, `ConfigRoutes.kt`, `WorkspaceRoutes.kt`, `StreamRoutes.kt`, `ServerRoutes.kt`)
- `VisionBenchServer/webapp/` (SvelteKit 5, Tailwind CSS, TypeScript, Vite)

## Startup and Koin wiring

`ServerMain.kt` sets `java.awt.headless = "true"` and parses CLI options with Picocli (`--port` default `5800`, `--mjpeg-port` default `1181`, `--nt-team`, `--nt-server`, `--no-overlay`, `--workspace`, `--pipeline`, `--source`).

Koin is started with:

- `eocvSimEngineModule` (core runtime)
- `eocvSimHeadlessModule` (`OffscreenSkiaOpenCvViewport`, headless crash/plugin/startup hooks)
- `EOCVSim.Parameters` and the `VisionBenchServer` instance

`VisionBenchServer.start()` launches an embedded Javalin server (with CORS enabled and optional static `/web` assets), registers all `ServerRoutes`, attaches WebSocket clients, and subscribes to engine events (`onInitFinished`, pipeline/source/tuner updates).

## Video streaming and overlay modes

- `ServerMatPoster` wraps WPILib `cscore` (`CvSource` + `MjpegServer`) on `--mjpeg-port` (default `1181`) to stream live output frames over MJPEG.
- When overlays are enabled, frames are routed through `OffscreenSkiaOpenCvViewport` / `PipelineRenderHook`; with `--no-overlay` (or toggled via `StreamRoutes`), raw pipeline frames can be streamed with minimal overhead.

## NetworkTables integration

`NetworkTablesBridge` optionally connects to an FRC NetworkTables 4 server (`--nt-team` or `--nt-server`, or starts a local NT server when omitted) to publish/synchronize simulator state with robot code or dashboards.
