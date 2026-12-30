# Implementation Plan: Agnostic Plugin APIs, Lazy Recovery Daemon, and Swing Parity

## Goals

1. **Eliminate host-specific branching in plugins** (`if (runtimeMode == DESKTOP) ... else ...`, `javax.swing.*`, `java.awt.*`) by standardizing UI-agnostic contracts in `Common`.
2. **Move and standardize the Recovery Daemon into VisionBench** (`Common` + `VisionBenchCore`) as a **lazy** platform service usable by any subsystem (`.paperproj` graphs, Java/config code editor buffers, plugins).
3. **Bring Swing parity to `VisionBenchDesktop`** for all agnostic descriptors and platform workflows, while keeping Desktop as a native Swing application (no full-webapp/WebView rewrite and no Monaco port to Swing).

---

## Current Gaps Observed

- **VisionGraphPlugin (`../EasyVision/VisionBenchPlugin`)**:
  - Imports `java.awt.Image`, `javax.swing.Icon`, `javax.swing.ImageIcon`, `javax.swing.JOptionPane`, `javax.swing.SwingUtilities`.
  - Branches on `eocvSimApi.runtimeMode == DESKTOP` vs `SERVER` for tab registration, recovery prompts (`syncServerRecoveryState()` vs Swing dialogs), and UI notifications.
  - Owns its own `RecoveryDaemonProcessManager` / `RecoveryDaemonClientMain` / `RecoveryData` tightly coupled to `VisionGraphProject`.
  - *(Note — recent refactor)* `VisionGraphProjectManager` has already been decomposed into `WebEditorSessionController` (WebProxyApi, dirty tracking, hot-swap, crash auto-restart) and `DesktopEditorLauncher` (`openWithSkiko`, `openWithBrowser`, `openWithLwjgl`), and `EOCVSimEngineImageStreamer` now takes `remoteUiHost` via constructor. This makes wiring `RecoveryApi` and separating native Desktop launchers from agnostic plugin APIs significantly cleaner.
- **`Common` Plugin API**:
  - `ApiIcon` was just introduced on `PipelineManagerApi.PipelineActionDescriptor`, but `WorkspaceActionDescriptor`, dialogs, notifications, and recovery are not yet unified around it or completely free of Swing types (`Icon`).
- **`VisionBenchDesktop`**:
  - Lacks Swing UI parity for several descriptors already rendered by `VisionBenchServer/webapp`: `PipelineActionDescriptor` + `ApiIcon`, `WorkspaceActionDescriptor` forms, `WorkspaceConfigSchema` interactive settings, `PipelineControlInfo` lock/unlock banner, and standardized recovery prompts.

---

## Phase 1: Lazy Standardized Recovery Daemon (`Common` + `VisionBenchCore`)

### 1.1 Agnostic Contract in `Common`
Create `Common/src/main/java/org/deltacv/eocvsim/plugin/api/RecoveryApi.kt`:
- **`RecoveryEntry`**:
  - `id: String` (deterministic key, e.g. hash of `ownerNamespace + workspacePath + originalPath`)
  - `ownerNamespace: String` (inferred automatically by the host for plugins; fixed namespace like `"visionbench.editor"` for core subsystems)
  - `workspacePath: String`
  - `originalPath: String` (relative or canonical path within workspace)
  - `label: String` (human-readable name, e.g. `MyPipeline.paperproj` or `AprilTagPipeline.java`)
  - `timestamp: Long`
  - `contentHash: String`
  - `payload: String` (UTF-8 text / JSON; extensible if binary/base64 is ever needed)
- **Methods on `RecoveryApi`**:
  - `recordSnapshot(originalPath: String, label: String, contentHash: String, payload: String)` — **triggers lazy startup** of the Recovery Daemon if not already running.
  - `clearSnapshot(originalPath: String)` — removes pending snapshot on clean save/discard (if daemon is running, notifies it; also deletes disk file if present).
  - `listPendingRecoveries(workspacePath: String): List<RecoveryEntry>` — reads disk index directly (**does not spawn the daemon**).
  - `registerHandler(onRecover: (RecoveryEntry) -> Boolean, onDiscard: (RecoveryEntry) -> Unit)` — registers subsystem callbacks for when the user chooses to recover or discard an entry.

### 1.2 Lazy Out-of-Process Daemon in `VisionBenchCore`
Create `VisionBenchCore/src/main/kotlin/com/github/serivesmejia/eocvsim/recovery/`:
- **`RecoveryManager`** (host-side coordinator):
  - **Lazy lifecycle**: Does **not** spawn any JVM on VisionBench startup or workspace open.
  - Spawns `RecoveryDaemonMain` via `JavaProcess` only on the first `recordSnapshot(...)` call.
  - Communicates over a lightweight local IPC channel (stdin/stdout JSON lines or local loopback socket) with commands: `RECORD`, `CLEAR`, `SHUTDOWN`.
  - On clean shutdown of VisionBench, sends `SHUTDOWN` and waits briefly for exit.
  - If VisionBench crashes (`SIGKILL`, native crash, power loss), the daemon detects EOF on its parent channel, flushes any buffered snapshots to `~/.eocvsim/recovery/<workspaceHash>/<entryId>.json`, and exits cleanly.
  - When no snapshots remain (all cleared) or after idle timeout with empty state, the daemon can optionally stay dormant or exit and re-spawn lazily on the next `recordSnapshot`.
- **On Workspace Open**:
  - `RecoveryManager.scanPending(workspaceDir)` reads `~/.eocvsim/recovery/<workspaceHash>/` directly from disk (fast, zero process spawn) and exposes pending entries to the active host UI (`VisionBenchServer` or `VisionBenchDesktop`).
  - Stale entries whose `contentHash` already matches the file on disk can be auto-pruned or flagged as identical.

### 1.3 Host UI & Subsystem Integration
- **`VisionBenchServer`**:
  - Replace plugin-specific recovery endpoints/state with generic `RecoveryManager` state in the WebSocket snapshot + `/api/recovery/recover` & `/api/recovery/discard` endpoints.
  - Webapp shows a single unified recovery prompt/banner for any pending `RecoveryEntry` (graphs, Java files, config files).
  - Wire the webapp's unsaved Monaco / `WorkspaceConfigEditor` buffers to `RecoveryApi` (debounced snapshot on dirty edit, clear on save/discard).
- **`VisionBenchDesktop`**:
  - Show a Swing recovery dialog/banner when opening a workspace with pending entries, invoking `RecoveryManager.recover(id)` / `discard(id)`.
- **`VisionGraphPlugin`**:
  - Remove `RecoveryDaemonProcessManager`, `RecoveryDaemonClientMain`, and `RecoveryData` from `VisionBenchPlugin`.
  - Call `recoveryApi.recordSnapshot(...)` from `WebEditorSessionController` (on dirty web edits) and Desktop editor dirty hooks, `clearSnapshot(...)` on save/close, and `registerHandler(...)` in `VisionGraphProjectManager` to restore/open recovered `.paperproj` content.

---

## Phase 2: UI-Agnostic Plugin APIs in `Common`

### 2.1 Standardize `ApiIcon` Across All Descriptors
- Keep `ApiIcon` (`Common/.../api/ApiIcon.kt`) as the single icon vocabulary for plugins.
- Add `apiIcon: ApiIcon? = null` to:
  - `WorkspaceActionDescriptor` (in `WorkspaceActionModels.kt`)
  - Dialog / Notification descriptors.
- Deprecate Swing `javax.swing.Icon` fields on `Common` descriptors (keeping them temporarily for binary compatibility where needed, never requiring them).

### 2.2 Agnostic Dialogs, Notifications, and Workspace File Hooks
- **`DialogFactoryApi` / `NotificationApi`** in `Common`:
  - Provide UI-agnostic `showInfo`, `showWarning`, `showError`, `showConfirm`, `showToast(title, message, level, icon: ApiIcon?)`.
  - `VisionBenchDesktop` implements them with Swing (`JOptionPane` / toast overlay).
  - `VisionBenchServer` implements them via WebSocket events -> webapp toast/modal system.
- **`WorkspaceApi` File Handlers & Hosted Editors**:
  - Unify how plugins register custom file extensions (e.g. `.paperproj`), open/focus editors, report dirty state, and handle host-triggered Save (`Save` / `Save All`) without checking `runtimeMode == DESKTOP` vs `SERVER` in the plugin.
  - Keep `eocvSimApi.runtimeMode` strictly for genuine native/platform differences (e.g. launching a native GLFW window in Desktop vs `HeadlessRemoteUiApp` in Server).

### 2.3 Unify Editor Session & RemoteUI Lifecycle (Keep Skiko in `VisionBenchPlugin`)
- **Keep Skiko (`SkikoDrawDataPanel`, `SkiaDrawDataRenderer`, etc.) inside `VisionBenchPlugin`** so `VisionBenchDesktop` remains pure Swing with zero Skiko native bloat.
- **Eliminate duplication between Web and Desktop `RemoteUi` sessions**:
  - Both Web (`HostedCanvasEditor.svelte`) and Desktop (`SkikoDrawDataPanel`) talk to the **same** `HeadlessRemoteUiApp` daemon + `RemoteUiHost` protocol.
  - Extract a single shared **`RemoteUiSessionController`** in `VisionBenchPlugin` that owns:
    - Lazy daemon startup, health/crash auto-restart, and `CountDownLatch` exit handling
    - Project open / hot-swap (`SwitchProject`)
    - Dirty tracking, host-triggered `Save` / `Save All`, and `RecoveryApi` snapshots
  - Only the thin surface binding differs per host:
    - **Server**: registers `WebProxyApi` route for `<HostedCanvasEditor>` via `WorkspaceApi` file-handler hooks.
    - **Desktop**: attaches `SkikoDrawDataPanel(remoteUiHost)` (or `DesktopEditorLauncher` for optional Browser/LWJGL modes).

### 2.4 Clean Up `VisionGraphPlugin`
- Remove all `javax.swing.*` and `java.awt.*` imports from `VisionGraphPlugin.kt`.
- Route all user prompts, notifications, recovery, pipeline actions, and workspace actions through the `Common` APIs, keeping `runtimeMode` strictly for the thin surface binding (`WebProxyApi` vs `DesktopEditorLauncher`).

---

## Phase 3: Swing Parity in `VisionBenchDesktop`

`VisionBenchDesktop` already implements `WorkspaceActionDescriptor` dynamic forms (`ProjectHeaderBar.kt`: `Text`, `TextArea`, `Number`, `Select`, `Checkbox`, `FileUpload`) and basic `PipelineActionDescriptor` buttons (`PipelineSelectorPanel.kt`). However, it is missing the newer platform features and UI refinements built for the webapp.

### 3.1 Missing Agnostic Feature Parity (Required)
1. **`ApiIcon` -> Swing Icon Mapper (`Icons.kt` / `SwingApiIcons.kt`)**:
   - Currently `PipelineSelectorPanel.kt:143` only reads legacy `action.icon` (`javax.swing.Icon`).
   - Implement a vector/SVG Swing icon resolver for every `ApiIcon` entry (using FlatLaf SVG icons / `FlatSVGIcon` or vector `Icon`s) and use it across `PipelineSelectorPanel`, `ProjectHeaderBar` workspace actions, dialogs, and recovery UI.
2. **`PipelineControlInfo` Lock & Bidirectional Unlock (`PipelineSelectorPanel.kt`, `SidebarPipelineTabPanel.kt`)**:
   - Currently `VisionBenchDesktop` has **zero** handling for `pipelineManager.activePipelineControl`.
   - Add a flat amber lock banner above the pipeline list (`"Locked by <ownerLabel>"`) with an **Unlock** button that releases the lease bidirectionally, disable manual pipeline switching while locked, and show the active/reason name in the selector.
3. **`WorkspaceConfigSchema` Interactive Settings Dialog (`WorkspaceConfigDialog.kt`)**:
   - Webapp has `WorkspaceConfigEditor.svelte` + `FolderPickerModal.svelte` driven by core + plugin `WorkspaceConfigSchema`s.
   - Add a Swing `WorkspaceConfigDialog` accessible from `ProjectHeaderBar` / `TopMenuBar` that renders any `WorkspaceConfigSchema` (grouped by core + plugin namespace, with a Swing directory chooser for path fields) and saves back to `eocvsim_workspace.json`.
4. **`RecoveryApi` Prompt & List (`RecoveryDialog.kt`)**:
   - On workspace open, if `RecoveryManager.scanPending(workspace)` is non-empty, show a clean Swing recovery dialog/banner listing pending `RecoveryEntry` items (label, subsystem/source, timestamp) with per-item or batch **Recover** / **Discard** actions.
5. **Non-blocking Toast / `NotificationApi` Overlay (`Visualizer.kt` / `ToastOverlay.kt`)**:
   - Webapp has `ToastHost.svelte` for non-blocking feedback (build status, save confirmation, action results).
   - Add a lightweight Swing `JLayeredPane` / glass-pane toast overlay in `Visualizer` implementing `NotificationApi`, instead of interrupting the user with modal `JOptionPane` popups for routine feedback.

### 3.2 High-Value UI/UX Parity (Recommended)
1. **Inline Search & Cleaner Rows in `SourceSelectorPanel.kt` and `PipelineSelectorPanel.kt`**:
   - Add quick inline search/filter for sources and pipelines (essential in workspaces with many cameras/pipelines).
   - Replace verbose right-side text/button clutter with clean left-side source-type icons (`ImageSource`, `CameraSource`, `VideoSource`, `HttpSource`, `Core`, `Java`, `Plugin`) and hover-revealed icon buttons (trashcan for non-default sources, `ApiIcon` pencil/action for pipelines) via a custom `ListCellRenderer` + mouse hover tracking.
2. **Tuner Tab Count & Clean Grouping (`SidebarPanel.kt`, `TunableFieldPanel.kt`)**:
   - Show live tunable field count in the tab label (`Tuner (N)`) and align FlatLaf spacing/borders so fields are cleanly grouped rather than cluttered.
3. **Clear `Paused` State & Controls (`Visualizer.kt`, `PipelineSelectorButtonsPanel.kt`)**:
   - Match the webapp's clear `Paused` status indicator and prominent `Resume` action when pipeline execution is paused.

### 3.3 Intentional Desktop Boundary (Out of Scope for Swing)
- **No Monaco / Split Code Editor in Swing**: Clicking "Edit" on a `.java` pipeline in `PipelineSelectorPanel` continues to open the file in the user's configured external IDE or system editor.

---

## Execution & Verification Order

1. **Phase 1**: Implement `RecoveryApi` (`Common`) + lazy `RecoveryManager` & `RecoveryDaemonMain` (`VisionBenchCore`) + Server/Desktop wiring -> verify with unit/integration tests for lazy spawn, crash persistence, and clean-exit pruning.
2. **Phase 2**: Add agnostic `DialogFactoryApi` / `NotificationApi` / `ApiIcon` extensions in `Common`, implement in `VisionBenchServer` & `VisionBenchDesktop`, and refactor `VisionGraphPlugin` to remove Swing/AWT imports and `DESKTOP`/`SERVER` UI branches.
3. **Phase 3**: Implement remaining Swing parity panels/dialogs in `VisionBenchDesktop` for `PipelineActionDescriptor`, `WorkspaceActionDescriptor`, `WorkspaceConfigSchema`, `PipelineControlInfo`, and `RecoveryApi`.
4. Verify full builds after each phase:
   - `.\gradlew.bat :Common:publishToMavenLocal :VisionBenchCore:test :VisionBenchDesktop:compileKotlin :VisionBenchServer:compileKotlin`
   - `npm --prefix VisionBenchServer/webapp run check && npm --prefix VisionBenchServer/webapp run build`
   - `..\EasyVision\gradlew.bat -p ..\EasyVision :VisionBenchPlugin:shadowJar`
