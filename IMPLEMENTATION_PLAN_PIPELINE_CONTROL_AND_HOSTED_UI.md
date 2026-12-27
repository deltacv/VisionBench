# Implementation Plan: Watchdog Pipeline Control Lease & Hosted VisionGraph UI Cleanup

## Goals
1. **Standardized Watchdog Pipeline Control Lease (`PipelineControlHandle`)**:
   - Allow a plugin (such as `VisionGraph` during live previz) to explicitly acquire exclusive control of `PipelineManager` instead of silently fighting `onPipelineChangeHook` / `onPauseHook`.
   - Use a **watchdog / TTL lease** (`ttlMs`, e.g., `5000ms`): the plugin must periodically call `handle.renew()` (e.g., every `1500ms`), and if it stops feeding the watchdog for `ttlMs` (due to crash, hang, or disconnect), `PipelineManager` automatically expires and releases the lock.
   - Surface the active lease in `VisionBenchServer` (`GET /api/status`, WS `pipelineControlChange`, `409 Conflict` on manual pipeline changes) and in the `webapp` (`PipelinePanel.svelte`), locking manual pipeline selection while allowing the user to explicitly click **Stop / Unlock** (`POST /api/pipelines/control/release`).
2. **Hide Redundant VisionGraph In-Canvas Windows in Hosted Webapp Mode (`--hosted`)**:
   - When `VisionGraph` runs embedded in `VisionBenchServer`'s webapp, suppress `InputSourceWindow` and `NodeEditor.streamWindowGroup` (`Preview` + `Maximize`) since the webapp already provides the `Input Source` selector and live stream viewport.

---

## Part 1: Watchdog Pipeline Control Lease

### 1.1 `Common` (`PipelineManagerApi.kt`)
File: `Common/src/main/java/org/deltacv/eocvsim/plugin/api/PipelineManagerApi.kt`

- Add `PipelineControlInfo` (serializable / DTO-friendly):
  ```kotlin
  data class PipelineControlInfo(
      val ownerNamespace: String,
      val ownerLabel: String,
      val reason: String,
      val ttlMs: Long,
      val expiresAtMs: Long,
      val canRelease: Boolean
  )
  ```
- Add `PipelineControlHandle`:
  ```kotlin
  interface PipelineControlHandle : AutoCloseable {
      val isActive: Boolean
      fun renew()
      fun release()
      override fun close() = release()
  }
  ```
- Add methods/properties on `PipelineManagerApi`:
  - `val activePipelineControl: PipelineControlInfo?`
  - `fun acquirePipelineControl(reason: String, label: String? = null, ttlMs: Long = 5000L, onReleaseRequested: (() -> Unit)? = null): PipelineControlHandle`
  - `fun releasePipelineControl(): Boolean`
  - Note: `ownerNamespace` (and default `ownerLabel` when `label == null`) is **never** passed by the plugin; `PipelineManagerApiImpl` infers it automatically on the host side from `owner.context.loader.pluginInfo.namespace` and `owner.context.loader.pluginInfo.name`.

### 1.2 `VisionBenchCore` (`PipelineManager` & `PipelineManagerApiImpl`)
Files:
- `VisionBenchCore/src/main/java/com/github/serivesmejia/eocvsim/pipeline/PipelineManager.kt`
- `VisionBenchCore/src/main/java/com/github/serivesmejia/eocvsim/plugin/api/impl/PipelineManagerApiImpl.kt`

Changes:
- Inside `PipelineManager`:
  - Store `private var activeControlLease: InternalControlLease? = null` containing `ownerNamespace`, `ownerLabel`, `reason`, `ttlMs`, `lastRenewedMs`, `token`, and `onReleaseRequested`.
  - Expose `val activeControlInfo: PipelineControlInfo?` and `val onPipelineControlChange = EventHandler("OnPipelineControlChange")`.
  - Add `checkControlWatchdog()` called on every `PipelineManager.update()` / `onUpdate` tick (and before checking `activeControlInfo`):
    - If `activeControlLease != null && System.currentTimeMillis() - activeControlLease.lastRenewedMs > activeControlLease.ttlMs`:
      - Log warning (`"Pipeline control lease for ${lease.ownerNamespace} expired (watchdog timeout)"`).
      - Clear `activeControlLease = null` and fire `onPipelineControlChange.run()`.
  - Add `acquireControl(ownerNamespace, label, reason, ttlMs, onReleaseRequested)`:
    - Replaces any existing lease (invoking previous `onReleaseRequested` if different owner) or rejects if strictly exclusive.
    - Sets `lastRenewedMs = System.currentTimeMillis()`, fires `onPipelineControlChange.run()`, returns a token-scoped handle.
  - Add `renewControl(token)`:
    - Updates `lastRenewedMs = System.currentTimeMillis()` if `activeControlLease?.token == token`.
  - Add `releaseControl(token = null, invokeCallback = false)`:
    - Clears `activeControlLease`, optionally invokes `onReleaseRequested` (when called by user/server unlock), and fires `onPipelineControlChange.run()`.
  - Guard `changePipeline(...)` / `pause(...)` for external callers when `activeControlLease != null` (while allowing `changePipelineAnonymous` / `resume` when called by the lease owner or with a valid owner token).
- Inside `PipelineManagerApiImpl`:
  - Infer `pluginNamespace` and default `pluginDisplayName` from `owner.context.loader.pluginInfo` (`namespace` and `name`), injecting them into `PipelineManager.acquireControl(...)`.
  - Track owned `PipelineControlHandle`s and release them automatically in `disableApi()`.

### 1.3 `VisionBenchServer` (`VisionBenchServer.kt` & `PipelineRoutes.kt`)
Files:
- `VisionBenchServer/src/main/java/com/github/serivesmejia/eocvsim/server/VisionBenchServer.kt`
- `VisionBenchServer/src/main/java/com/github/serivesmejia/eocvsim/server/routes/PipelineRoutes.kt`

Changes:
- Attach listener to `pipelineManager.onPipelineControlChange` in `VisionBenchServer.kt`:
  - Broadcast WS event `pipelineControlChange` with `data = pipelineManager.activeControlInfo` (or `null` when released).
- Include `pipelineControl` in `GET /api/status`.
- In `POST /api/pipelines/select` (and `POST /api/pipelines/pause`):
  - Check `pipelineManager.activeControlInfo` first; if non-null, return `409 Conflict` with `{ "error": "Pipeline is controlled by ...", "control": ... }`.
- Add `POST /api/pipelines/control/release`:
  - Calls `pipelineManager.releaseControl(invokeCallback = true)` and returns `{ "ok": true }`.

### 1.4 `VisionBenchServer/webapp` (`types.ts`, `benchClient.svelte.ts`, `PipelinePanel.svelte`)
Files:
- `VisionBenchServer/webapp/src/lib/types.ts`
- `VisionBenchServer/webapp/src/lib/benchClient.svelte.ts`
- `VisionBenchServer/webapp/src/lib/components/PipelinePanel.svelte`
- `VisionBenchServer/webapp/src/routes/+page.svelte`

Changes:
- Add `PipelineControlInfo` to `types.ts` and `pipelineControl?: PipelineControlInfo | null` to `StatusResponse`.
- In `benchClient.svelte.ts`:
  - Handle WS event `case 'pipelineControlChange':` updating `status.pipelineControl`.
  - Add `releasePipelineControl()` calling `POST /api/pipelines/control/release`.
- In `PipelinePanel.svelte`:
  - Accept `pipelineControl` and `onReleasePipelineControl` props.
  - When `pipelineControl != null`:
    - Render a flat inline notice in the **Pipelines** header/banner: `Controlled by {pipelineControl.ownerLabel} — {pipelineControl.reason}` with a **Stop / Unlock** button (`onReleasePipelineControl`).
    - Disable manual pipeline selection (when collapsed, disable the dropdown/select interaction; when expanded, disable row selection buttons and show muted styling).

### 1.5 `EasyVision/VisionBenchPlugin` (`EOCVSimPrevizSession.kt`)
File: `../EasyVision/VisionBenchPlugin/src/main/kotlin/org/deltacv/visiongraph/plugin/previz/EOCVSimPrevizSession.kt`

Changes:
- Replace the `onPipelineChangeHook` / `onPauseHook` fighting logic with:
  - Acquire `controlHandle = eocvSimApi.pipelineManagerApi.acquirePipelineControl(reason = "Live Previz ($sessionName)", ttlMs = 5000L, onReleaseRequested = { stopPreviz() })` (with `ownerNamespace` and `ownerLabel` inferred automatically by `PipelineManagerApiImpl`).
  - Feed the watchdog every `1500ms` via a daemon timer/executor (or `onMainUpdate` hook while `previzRunning == true` AND the VisionGraph IPC process is alive).
  - If VisionGraph IPC crashes or stops responding, stop feeding the watchdog (or `stopPreviz()` releases `controlHandle?.release()` immediately).

---

## Part 2: Suppress Redundant VisionGraph UI in Hosted Webapp Mode (`--hosted`)

### 2.1 `EasyVision/VisionBenchPlugin` (`VisionGraphProcessRunner.kt`, `VisionGraphProjectManager.kt`, `VisionGraphIpcMain.kt`)
Files:
- `../EasyVision/VisionBenchPlugin/src/main/kotlin/org/deltacv/visiongraph/plugin/VisionGraphProcessRunner.kt`
- `../EasyVision/VisionBenchPlugin/src/main/kotlin/org/deltacv/visiongraph/plugin/project/VisionGraphProjectManager.kt`
- `../EasyVision/VisionBenchPlugin/src/main/kotlin/org/deltacv/visiongraph/plugin/VisionGraphIpcMain.kt`

Changes:
- Add `hosted: Boolean = false` parameter to `VisionGraphProcessRunner.execPaperVision(classpath, remoteUi, hosted)`:
  - Pass `--hosted` CLI arg when `hosted == true`.
- In `VisionGraphProjectManager.openWithServerWebProxy(...)` (and crash auto-restart in `attachWebExitHandler`), pass `hosted = true`.
- In `VisionGraphIpcMain`:
  - Add `@CommandLine.Option(names = ["--hosted"]) var hosted: Boolean = false`.
  - When `hosted == true`:
    - Set `visionGraph.nodeEditor.showPrevizStreamWindow = false` (so `Preview` + `Maximize` `streamWindowGroup` is not shown).
    - Skip adding `InputSourceWindow` to `visionGraph.nodeEditor.streamWindowGroup`.

### 2.2 `EasyVision/VisionGraph` (`NodeEditor.kt`)
File: `../EasyVision/VisionGraph/src/main/kotlin/org/deltacv/visiongraph/editor/NodeEditor.kt`

Changes:
- Add `var showPrevizStreamWindow: Boolean = true`.
- In `setupPrevizHandlers()`:
  - Only enable/restore `streamWindowGroup` on `onPrevizStart` if `showPrevizStreamWindow` is `true` (and still allow individual attribute `ImageDisplayNode`s if desired).

---

## Verification Plan
1. **Unit & Integration Tests (`EOCV-Sim`)**:
   - `.\gradlew.bat :Common:publishToMavenLocal "-PpublishVersion=2027.1.0-dev-3" -PlowercaseCoords :VisionBenchCore:test :VisionBenchServer:test`
   - Add tests in `VisionBenchCore` for `PipelineControlHandle`: acquire, renew, automatic watchdog expiration after `ttlMs`, external `changePipeline` rejection while locked, and `disableApi()` cleanup.
2. **Frontend Check & Build**:
   - `npm --prefix VisionBenchServer/webapp run check && npm --prefix VisionBenchServer/webapp run build`
3. **Plugin ShadowJar (`EasyVision`)**:
   - `..\EasyVision\gradlew.bat -p ..\EasyVision :VisionBenchPlugin:shadowJar "-Dorg.gradle.java.home=C:\Users\chinc\.jdks\temurin-25.0.3"`
