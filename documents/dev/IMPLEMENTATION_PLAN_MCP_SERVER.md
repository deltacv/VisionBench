# Future Plan: VisionBench MCP Server Integration

> **Status:** Proposed / Future Plan  
> **Scope:** `VisionBenchServer`, `VisionBenchCore`, and Plugin Ecosystem (including Java pipelines & VisionGraph)

---

## 1. Goal

Expose VisionBench runtime controls, workspace/Java pipeline editing, live frame inspection, and plugin-hosted editors (such as VisionGraph) through **MCP (Model Context Protocol)** so external AI agents (Antigravity, Cursor, Claude, etc.) can interact with VisionBench in a closed loop:

1. Select input sources and pipelines.
2. Inspect live frames (`capture_frame`) and telemetry/FPS.
3. Tune live `@Tunable` variables and verify visual output.
4. Edit Java pipeline files, run ECJ diagnostics / workspace builds, and reload pipelines.
5. Manipulate plugin-managed artifacts (e.g. VisionGraph `.paperproj` graphs) safely without desynchronizing in-memory daemon state.

---

## 2. Existing Infrastructure

Most of the underlying runtime capabilities already exist as HTTP/internal APIs in `VisionBenchServer`:

- **Pipelines & Execution:** `VisionBenchServer/src/main/java/com/github/serivesmejia/eocvsim/server/routes/PipelineRoutes.kt`
- **Input Sources:** `VisionBenchServer/src/main/java/com/github/serivesmejia/eocvsim/server/routes/SourceRoutes.kt`
- **Live Tuner:** `VisionBenchServer/src/main/java/com/github/serivesmejia/eocvsim/server/routes/TunerRoutes.kt`
- **Java Editor, Completions & ECJ Diagnostics:** `EditorRoutes.kt`, `EcjDiagnosticsRunner.kt`, `JavaCompletionProvider.kt`
- **Workspace Files & Builds:** `WorkspaceRoutes.kt`
- **MJPEG Stream / Frames:** `StreamRoutes.kt`
- **Config & Plugin Proxy:** `ConfigRoutes.kt`, `PluginProxyRoutes.kt`

---

## 3. Proposed Phased Roadmap

### Phase 1 — Core Runtime & Frame Loop (MVP)
Start with either a lightweight `stdio` bridge (Node/TS or Python calling `VisionBenchServer` HTTP endpoints) or an embedded `/mcp` endpoint.

Initial toolset:
- `get_status` — active pipeline, source, FPS, pause state, build status, pipeline lock state.
- `list_pipelines` / `select_pipeline`
- `list_sources` / `select_source`
- `pause_resume`
- `get_tunables` / `set_tunable`
- `capture_frame` — returns a single JPEG/PNG snapshot from the active pipeline output as an MCP image content block so multimodal models can visually inspect results.
- `trigger_build` — compiles and reloads workspace pipelines.

### Phase 2 — Native Embedded `/mcp` Endpoint & Java Code Tools
Embed an MCP server directly inside `VisionBenchServer` (e.g. via `io.modelcontextprotocol:kotlin-sdk` over Streamable HTTP at `http://127.0.0.1:<port>/mcp`) so no external bridge process is required.

Additional tools & resources:
- Workspace file listing, reading, and writing scoped to the active workspace sandbox.
- `get_java_diagnostics` — exposes `EcjDiagnosticsRunner` errors/warnings directly to the agent before running a full Gradle/workspace build.
- MCP **Resources** for live telemetry, build output logs, and active pipeline metadata.

### Phase 3 — VisionGraph & Plugin Tool Extensibility
Editing `.paperproj` files directly on disk while a VisionGraph daemon is active in memory risks desynchronization. To support VisionGraph cleanly:
- Extend the plugin API (`WorkspaceActionDescriptor` / `WorkspaceFileEditorDescriptor` or a dedicated MCP tool registration hook) so plugins can register domain-specific MCP tools.
- Route VisionGraph operations (`get_graph`, `add_node`, `connect_nodes`, `set_node_param`, `export_java`) through the plugin/proxy layer so the live daemon remains the single source of truth.

---

## 4. Security & Guardrails

Because VisionBench compiles and executes arbitrary Java code in the active workspace:
- **Loopback only:** Bind `/mcp` strictly to `127.0.0.1` by default; never expose it on LAN interfaces without explicit user opt-in.
- **Authorization / SuperAccess:** Gate mutating or code-execution tools (workspace writes, builds, plugin actions) behind an optional bearer token or `SuperAccess` confirmation when enabled.
- **Opt-in toggle:** Expose a setting in `Config` (disabled or localhost-restricted by default) to enable/disable the MCP endpoint.
