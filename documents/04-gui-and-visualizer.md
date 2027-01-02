# GUI and visualizer subsystem

## Purpose and scope

The GUI subsystem is the desktop shell around the simulator. It is responsible for the user-facing window, viewport display, control panels, dialogs, and interaction points that let a user select sources, choose pipelines, tune variables, and inspect runtime output.

The main implementation is `VisionBenchDesktop/src/main/java/com/github/serivesmejia/eocvsim/gui/Visualizer.kt`, and the desktop subsystem also includes related UI components in `VisionBenchDesktop/src/main/java/com/github/serivesmejia/eocvsim/` packages such as:

- `gui/component/visualizer/`
- `gui/component/tuner/`
- `gui/dialog/`
- `gui/component/input/`

This is one of the most visible parts of the app because it is where the actual “simulator” experience is presented.

## The `Visualizer` class

`Visualizer` is the main Swing host. It extends `OrchestrableSubsystemBase` and participates in the app lifecycle, which means it has explicit init and teardown behavior and is created as a managed runtime component.

It owns and builds the primary application window, including:

- the main `JFrame`
- the viewport area where OpenCV output is displayed
- the menu bar and window title
- the sidebar pipeline/opmode tabs
- source selector and pipeline selector panels
- the tuner UI area
- plugin-attached GUIs

The visualizer gathers runtime dependencies from Koin, including the config manager, input source manager, pipeline manager, workspace manager, and recording manager.

## Viewport and rendering setup

`DesktopModule.kt` provides a singleton `SwingOpenCvViewport` from the `FtcVision` module (bound to `OpenCvViewport`), which `Visualizer` injects and attaches to the frame:

- `viewport` is instantiated in `eocvSimDesktopModule` with a default size (`1080x720`) and descriptor string
- `Visualizer` initializes and styles the viewport based on theme
- the FPS meter is enabled or disabled according to `config.showFpsMeter`

This viewport is the place where live image output, pipeline overlay, and timing statistics are visible. It is also the target of the active pipeline’s output publishing.

## Rendering flow from pipeline to screen

The render path is one of the most important parts of the system:

1. the active input source produces a `Mat`
2. the pipeline processes that `Mat`
3. the pipeline manager posts the output to registered output posters
4. the viewport receives those output matrices
5. the viewport renders them to a Swing/Skia canvas
6. if enabled, the FPS meter and timing stats overlay are drawn
7. user pipeline draw hooks can add additional annotations on top

The render hook is a key concept here. `Visualizer` wires an OpenCv viewport `RenderHook` that calls the active pipeline’s `onDrawFrame()` when initialized. This lets user pipelines annotate the output frame without the pipeline manager needing to coordinate UI drawing directly.

## Sidebar and source controls

The sidebar (`SidebarPanel`) organizes controls into tabs (`Pipeline`, `OpMode`, and plugin-attached tabs) topped by `ProjectHeaderBar`, which provides quick project switching, creation, and workspace actions.

Inside `SidebarPipelineTabPanel`, the **Pipelines** (`PipelineSelectorPanel`) and **Sources** (`SourceSelectorPanel`) sections use a mutually exclusive collapsible accordion (`CollapsibleSelectorSupport.kt`):

- Both start **collapsed**, showing a single compact row with the active item’s icon, name, and a down chevron—leaving vertical space for `TelemetryPanel`.
- Expanding one automatically collapses the other. The expanded box reveals a live search field pre-filled (and selected) with the active name, filtering as soon as the user types and collapsing on `Escape`.
- **Header action pills**: `PipelineSelectorPanel` places compact `Pause`/`Resume` (fixed to the wider of the two labels so the header never shifts) and `Record` toggles in its header row alongside any contextual pipeline action button; `SourceSelectorPanel` places `Delete` and `Create` in its header row, with item counts shown on both (`Pipelines (N)` and `Sources (N)`).
- **Name disambiguation**: when multiple pipelines share the same `simpleName`, `PipelineNameDisambiguator` prepends the minimal distinguishing package/path suffix (compacted if long) so the pipeline name always stays visible, while hovering shows the full class name in a tooltip.
- **Control lock banner**: when a plugin or watchdog holds a `PipelineControlInfo` lease, `PipelineSelectorPanel` collapses, locks expansion, and displays an amber `Locked by …` banner with an `Unlock` button if `canRelease` is true.

The visualizer also holds references to:

- `sidebarPanel`, `sidebarPipelineTabPanel`, `sidebarOpModeTabPanel`
- `pipelineSelectorPanel`, `sourceSelectorPanel`, `opModeSelectorPanel`
- `tunerCollapsible`

## Embedded canvas editor tabs

`Visualizer` hosts a `mainTabbedPane` so workspace files with a registered `WorkspaceFileEditorDescriptor.onOpenCanvas` (such as `.paperproj` VisionGraph graphs) open directly as closable tabs alongside the main viewport:

- `openWorkspaceFileEditor(relativePath)` opens the tab immediately with `InitializingIndicatorPanel` (showing the animated `0 o o` / `Initializing` indicator after an 800 ms delay) while `onOpenCanvas` runs on a background thread—keeping the Swing EDT responsive during cold daemon startup.
- Once `CanvasEditorOpenResult.Ready(renderer)` returns, `SkikoCanvasTabPanel` (`SkiaLayer` + `SkikoCanvasRenderer`) replaces the indicator and receives pointer, keyboard, wheel, and DPI-scaled resize events.
- Switching away or closing an editor tab checks `editor.isDirty` and prompts to save or discard changes before calling `onClose` and disposing the `SkiaLayer`.

## Dialogs and modal windows

The UI relies on `DialogFactory` to centralize modal dialogs. These dialogs cover many runtime actions, including:

- splash screens and initialization messages,
- welcome screens,
- plugin output,
- about and help dialogs,
- workspace creation,
- config dialogs,
- pipeline output and error windows,
- source-loading errors,
- security review prompts such as SuperAccess approval.

This keeps the UI logic cleaner and reduces scattered Swing instantiation across the codebase.

## Event-driven UI behavior

The visualizer responds to runtime events, not just static UI actions. It listens for state changes like:

- source initialization errors,
- plugin GUI attachments,
- pipeline changes,
- lifecycle events,
- startup completion.

This makes the UI feel like a live control surface rather than a static window. It is especially important in a simulator where user code, source files, and plugin behaviors can change at runtime.

## Theme and lifecycle integration

The visualizer is theme-aware and supports live OS theme synchronization via `OsThemeDetector`. It installs the configured UI theme at initialization time and updates the viewport’s dark mode state accordingly. It also manages frame title updates, maximize state, taskbar icon behavior, and clean teardown depending on lifecycle signals.

This keeps the desktop experience polished while still leaving the low-level rendering and runtime logic in the correct architectural layers.

## Why the GUI subsystem matters

The GUI looks like the app’s “front end,” but it is more than just a shell. It is where the simulator makes its main value visible: it gives users a controlled, interactive environment to run, inspect, and tune OpenCV-based workflows. The actual computations still happen in the pipeline and input systems, but the visualizer is the component responsible for exposing them in a usable way.
