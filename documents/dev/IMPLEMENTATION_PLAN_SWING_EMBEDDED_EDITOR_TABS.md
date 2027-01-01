# Implementation Plan: Embedded Plugin Editor Tabs in Swing (`VisionBenchDesktop`)

## 1. Goal & UX Requirements

Replace the current Desktop behavior where opening a VisionGraph project hides the main `Visualizer` window and spawns a separate `JFrame` (`DesktopEditorLauncher.openWithSkiko`). Instead:

1. **Tabbed main window:** `Visualizer` hosts a top-level `JTabbedPane` with:
   - **Tab 0 (`Visualizer`):** the existing viewport + sidebar (permanent, non-closable).
   - **Tab 1 (Active Editor):** at most **one** plugin editor project open at a time, with a clear tab title, optional dirty indicator (`*`), and a clearly visible **`X`** close button.
2. **Unsaved changes guard:** Trying to close the editor tab (`X`), switch back to `Visualizer`, open another editor file, or close the application window while `editor.isDirty(path) == true` prompts **Save / Discard / Cancel** before proceeding.
1. **Strict, type-safe editor targets (`onOpenWeb` vs `onOpenCanvas`):**
   - Reuse `WorkspaceFileEditorDescriptor` (`onClose`, `onSave`, `onDiscard`, `isDirty`) and `WebProxyApi` across both `VisionBenchServer` and `VisionBenchDesktop`.
   - Split `onOpen` into two strictly typed handlers on `WorkspaceFileEditorDescriptor` (`onOpenWeb` for `SERVER` returning a web `basePath`, and `onOpenCanvas` for `DESKTOP` returning a `SkikoCanvasRenderer`), so it is **impossible at compile time** to pass a URL to Desktop or a Skiko renderer to Web.
   - **Zero** `Any` → `JComponent` casts in `Common`.
   - **Zero** knowledge of VisionGraph's private `ImDrawData` (`0x02` / `0x03`..`0x05`) protocol in `VisionBench`.
   - `WorkspaceActionResult` stays untouched for `WorkspaceActionDescriptor` / `PipelineActionDescriptor`.

---

## 2. Architecture Overview

```
┌─────────────────────────────────────────────────────────────────────────┐
│ Common (UI-agnostic plugin APIs)                                        │
│  • WorkspaceFileEditorDescriptor                                        │
│    - onOpenWeb(relativePath) -> WebEditorOpenResult (basePath)          │
│    - onOpenCanvas(relativePath) -> CanvasEditorOpenResult (renderer)    │
│    - shared: onClose, onSave, onDiscard, isDirty                        │
│  • SkikoCanvasRenderer + SkikoCanvasHandle (org.jetbrains.skia.Canvas)  │
│  • WebProxyApi (existing in-memory HTTP/WS interfaces)                  │
└───────────────┬─────────────────────────────────────────┬───────────────┘
                │                                         │
                ▼                                         ▼
┌───────────────────────────────┐         ┌───────────────────────────────┐
│ VisionBenchServer (Webapp)    │         │ VisionBenchDesktop (Swing)    │
│ • Calls editor.onOpenWeb      │         │ • DesktopWebProxyRegistry     │
│ • HostedCanvasEditor.svelte   │         │ • JTabbedPane in Visualizer   │
│   renders via WebGL/JPEG WS   │         │ • Calls editor.onOpenCanvas   │
└───────────────────────────────┘         │ • SkikoCanvasTabPanel         │
                                          └───────────────────────────────┘
```

---

## 3. Detailed Changes by Module

### 3.1 `Common` — Typed Skiko Canvas Contract
- **Files:**
  - `Common/src/main/java/org/deltacv/eocvsim/plugin/api/SkikoCanvasApi.kt` (new)
  - `Common/src/main/java/org/deltacv/eocvsim/plugin/api/WorkspaceConfigModels.kt`
  - *(Optional cleanup)* `Common/build.gradle`: replace the 5 platform-specific `skiko-awt-runtime-*` `api` dependencies with `api("org.jetbrains.skiko:skiko-awt:$skiko_version")` so `Common` provides `org.jetbrains.skia.Canvas` without bundling all 5 native runtimes.
- **API Design:**
  ```kotlin
  enum class SkikoCursor {
      DEFAULT, HAND, TEXT, CROSSHAIR, RESIZE_EW, RESIZE_NS, RESIZE_NWSE, RESIZE_NESW
  }

  interface SkikoCanvasHandle {
      fun requestRepaint()
      fun setCursor(cursor: SkikoCursor) {}
      fun close()
  }

  interface SkikoCanvasRenderer {
      fun onAttach(handle: SkikoCanvasHandle) {}
      fun onRender(canvas: org.jetbrains.skia.Canvas, width: Int, height: Int, dpi: Float)
      fun onResize(width: Int, height: Int, dpi: Float) {}
      fun onPointerMove(x: Float, y: Float) {}
      fun onPointerButton(button: Int, pressed: Boolean, x: Float, y: Float) {}
      fun onWheel(deltaX: Float, deltaY: Float, x: Float, y: Float) {}
      fun onKey(keyCode: Int, pressed: Boolean, modifiers: Int) {}
      fun onTextInput(text: String) {}
      fun onFocusChanged(focused: Boolean) {}
      fun onDetach() {}
  }
  ```
- In `WorkspaceFileEditorDescriptor` (`WorkspaceConfigModels.kt`):
  - Keep `WorkspaceActionResult` unchanged.
  - Replace/split `onOpen` into strictly typed target handlers and results so a URL can never be returned to Desktop and a `SkikoCanvasRenderer` can never be returned to Web:
    ```kotlin
    sealed interface WebEditorOpenResult {
        data class Ready(val basePath: String, val message: String? = null) : WebEditorOpenResult
        data class Failed(val message: String) : WebEditorOpenResult
    }

    sealed interface CanvasEditorOpenResult {
        data class Ready(val renderer: SkikoCanvasRenderer, val message: String? = null) : CanvasEditorOpenResult
        data class Failed(val message: String) : CanvasEditorOpenResult
    }

    data class WorkspaceFileEditorDescriptor(
        val id: String,
        val label: String,
        val extensions: List<String>,
        val onOpenWeb: ((relativePath: String) -> WebEditorOpenResult)? = null,
        val onOpenCanvas: ((relativePath: String) -> CanvasEditorOpenResult)? = null,
        val onClose: ((relativePath: String) -> Unit)? = null,
        val onSave: ((relativePath: String) -> WorkspaceActionResult)? = null,
        val onDiscard: ((relativePath: String) -> Unit)? = null,
        val isDirty: ((relativePath: String) -> Boolean)? = null
    ) {
        init {
            require(onOpenWeb != null || onOpenCanvas != null) {
                "WorkspaceFileEditorDescriptor must provide at least one of onOpenWeb or onOpenCanvas"
            }
        }
    }
    ```
  - `VisionBenchServer` (`EditorRoutes.kt` `/api/editor/file-handlers` & `/api/editor/file-handlers/open`) filters to `onOpenWeb != null` and **only** invokes `editor.onOpenWeb` (returning `501` if a web-unsupported editor is called directly).
  - `VisionBenchDesktop` (`Visualizer.openWorkspaceFileEditor`) filters to `onOpenCanvas != null` and **only** invokes `editor.onOpenCanvas` (so plugins that intentionally omit `onOpenCanvas` or `onOpenWeb` are cleanly treated as unsupported in that runtime).

---

### 3.2 `VisionBenchDesktop` — In-Memory `WebProxyRegistry`, `SkikoCanvasTabPanel` & `Visualizer` Tabs

1. **In-memory `DesktopWebProxyRegistry`**
   - **Files:**
     - `VisionBenchDesktop/src/main/java/com/github/serivesmejia/eocvsim/plugin/DesktopWebProxyRegistry.kt` (new)
     - `VisionBenchDesktop/src/main/java/com/github/serivesmejia/eocvsim/DesktopModule.kt`
   - Implements `WebProxyRegistry` in memory (no HTTP server or ports) and binds it in `DesktopModule` so `WebProxyApi.isSupported` is `true` in Desktop as well.
   - Allows plugins to register `PluginProxyTarget`s and handle in-process `PluginHttpHandler` / `PluginWsHandler` endpoints if needed.

2. **`SkikoCanvasTabPanel`**
   - **File:** `VisionBenchDesktop/src/main/java/com/github/serivesmejia/eocvsim/gui/component/visualizer/SkikoCanvasTabPanel.kt` (new)
   - A Swing `JPanel(BorderLayout())` wrapping `org.jetbrains.skiko.SkiaLayer`:
     - Implements `SkikoCanvasHandle` (`requestRepaint()` → `skiaLayer.needRedraw()`, `setCursor(...)` → maps `SkikoCursor` to AWT `Cursor`, `close()` → notifies host tab close).
     - Registers `skikoRenderer` on `skiaLayer` to invoke `renderer.onRender(canvas, width, height, dpi)`.
     - Attaches AWT `MouseAdapter`, `MouseMotionAdapter`, `MouseWheelListener`, `KeyAdapter`, `FocusAdapter`, and `ComponentAdapter` (resize) forwarding normalized coordinates/modifiers to `SkikoCanvasRenderer`.
     - Provides `dispose()` which calls `renderer.onDetach()` and `skiaLayer.dispose()`.

3. **`Visualizer` Tab Host (`JTabbedPane`)**
   - **File:** `VisionBenchDesktop/src/main/java/com/github/serivesmejia/eocvsim/gui/Visualizer.kt`
   - Wrap the existing `JSplitPane` (viewport + sidebar) as **Tab 0 (`"Visualizer"`)** inside a `JTabbedPane` in `frame.contentPane`.
   - Maintain single active editor state:
     - `activeEditorPath: String?`
     - `activeEditorDescriptor: WorkspaceFileEditorDescriptor?`
     - `activeEditorPanel: SkikoCanvasTabPanel?`
   - **Custom Tab Header with `X` button:**
     - Tab 0 has a plain label (`"Visualizer"`), no close button.
     - Tab 1 renders `JPanel(FlowLayout(FlowLayout.LEFT, 6, 0))` with title label (`fileName` + `*` when dirty) and a crisp **`×` (`X`)** `JButton` with hover highlight and tooltip `"Close editor"`.
   - **Opening an editor (`openWorkspaceFileEditor(relativePath)`):**
     1. If `activeEditorPath == relativePath`: focus Tab 1 and return.
     2. If another editor is already open: run `confirmAndCloseActiveEditor()` first; abort if user cancels.
     3. Resolve `editor = workspaceManager.findFileEditorForPath(relativePath)` and `val openCanvas = editor?.onOpenCanvas`.
     4. Call `when (val result = openCanvas(relativePath))`:
        - `CanvasEditorOpenResult.Ready`: mount `SkikoCanvasTabPanel(result.renderer)` as Tab 1, switch to Tab 1, and deactivate `SwingOpenCvViewport`.
        - `CanvasEditorOpenResult.Failed`: show error toast/dialog without opening a tab.
   - **Unsaved Changes Guard (`confirmSaveOrDiscardIfDirty()`):**
     - Triggered when:
       - Clicking the **`X`** button on Tab 1
       - Switching from Tab 1 back to Tab 0 (`Visualizer`)
       - Opening a different editor file while Tab 1 is open
       - Closing the main `JFrame` (`onBeforeClose` / `windowClosing`)
     - Checks `editor.isDirty?.invoke(path) == true`:
       - Shows `JOptionPane` (`"Save"`, `"Discard"`, `"Cancel"`):
         - **Save:** calls `editor.onSave?.invoke(path)`; if `!saveResult.success`, shows error and aborts.
         - **Discard:** calls `editor.onDiscard?.invoke(path)`.
         - **Cancel:** aborts tab switch / close (reverts `tabbedPane.selectedIndex = 1` if triggered by tab change).
     - On close (`X` or replacing editor): calls `editor.onClose?.invoke(path)`, disposes `SkikoCanvasTabPanel`, removes Tab 1, and reactivates `SwingOpenCvViewport`.

4. **Desktop Action Integration (`PipelineSelectorPanel` & `ProjectHeaderBar`)**
   - **Files:**
     - `VisionBenchDesktop/src/main/java/com/github/serivesmejia/eocvsim/gui/component/visualizer/ProjectHeaderBar.kt`
   - When `executeWorkspaceActionWithSwingUi` or `executePipelineActionWithSwingUi` receives a `WorkspaceActionResult` with `openUrl?.startsWith("#code:")` (e.g. `#code:visiongraph/MyPipeline.paperproj`), invoke `visualizer.openWorkspaceFileEditor(path)` on the EDT so declarative actions open directly inside the embedded Swing tab.

---

### 3.3 `EasyVision/VisionBenchPlugin` — Unified `WebEditorSessionController` + `VisionGraphSkikoCanvasRenderer`

- **Files:**
  - `VisionBenchPlugin/src/main/kotlin/org/deltacv/visiongraph/plugin/project/WebEditorSessionController.kt`
  - `VisionBenchPlugin/src/main/kotlin/org/deltacv/visiongraph/plugin/project/VisionGraphSkikoCanvasRenderer.kt` (new, adapting `SkikoDrawDataPanel` / `SkiaDrawDataRenderer` + `SkiaTextureStore`)
  - `VisionBenchPlugin/src/main/kotlin/org/deltacv/visiongraph/plugin/VisionGraphPlugin.kt`
- **Changes:**
  1. Update `WebEditorSessionController` so `WorkspaceFileEditorDescriptor` wires both `onOpenWeb` and `onOpenCanvas`:
     - `onOpenWeb = { relPath -> ... }` starts `BrowserUiFrontend` + `WebProxyApi` and returns `WebEditorOpenResult.Ready(basePath)`.
     - `onOpenCanvas = { relPath -> ... }` attaches `VisionGraphSkikoCanvasRenderer` to `VisionGraphProcessRunner.remoteUiHost` (using `SkiaDrawDataRenderer` + `SkiaTextureStore` + `AwtKeyMapper` / JSON event responses, calling `handle.requestRepaint()` on each new `0x02` drawData frame), starts `execPaperVision(classpath, remoteUi = true)` if not running (or sends `SwitchProjectMessage` if already running), and returns `CanvasEditorOpenResult.Ready(renderer)`.
  3. Update `VisionGraphPlugin`'s `PipelineActionDescriptor` / `WorkspaceActionDescriptor` ("Edit in VisionGraph" / "New VisionGraph Pipeline") so in `DESKTOP` they return `WorkspaceActionResult(success = true, openUrl = "#code:$relPath")` (or open via `WorkspaceFileEditorDescriptor`), triggering the embedded `Visualizer` tab instead of hiding `eocvFrame` and spawning a separate `JFrame`.
  4. Keep `onSave`, `onDiscard`, `isDirty`, `onClose`, and `RecoveryManager` logic 100% shared between `SERVER` and `DESKTOP`.

---

## 4. Verification Plan

1. **Build & Unit Tests (`EOCV-Sim`):**
   - `./gradlew :Common:test :VisionBenchCore:test :VisionBenchDesktop:compileKotlin :VisionBenchServer:test`
2. **Plugin Build (`EasyVision/VisionBenchPlugin`):**
   - Build `VisionGraphPlugin-*-all.jar` and deploy to `~/.eocvsim/plugins/`.
3. **Manual Desktop Swing UX Checklist:**
   - Open a VisionGraph pipeline from `Pipelines` contextual action or `ProjectHeaderBar` → opens in Tab 1 inside the main Swing window without hiding `Visualizer`.
   - Confirm only 1 editor tab can be open at a time (opening a second `.paperproj` prompts if dirty, then replaces Tab 1).
   - Edit a node (making `isDirty == true`) → click Tab 0 (`Visualizer`) → verify **Save / Discard / Cancel** prompt appears; **Cancel** keeps Tab 1 active; **Save** persists and switches; **Discard** reverts and switches.
   - Click the **`X`** button on Tab 1 → prompts if dirty, closes `VisionGraph` editor cleanly, removes Tab 1, and reactivates `SwingOpenCvViewport` in Tab 0.
   - Close main `JFrame` while Tab 1 is dirty → prompts before exit.
