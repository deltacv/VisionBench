# Implementation Plan: Typed Backend/Frontend API Contracts

This plan eliminates structural mismatches between `VisionBenchServer` (Javalin + Jackson in Kotlin) and `VisionBenchServer/webapp` (SvelteKit + TypeScript) by establishing a single typed source of truth, automated TypeScript generation, and contract tests.

---

## Problem Statement

Currently, many routes in `VisionBenchServer` return untyped `mapOf(...)` payloads and `VisionBenchServer/webapp/src/lib/types.ts` is maintained manually. This has caused runtime mismatches (e.g., `status.overlay` vs `overlayEnabled`, `/api/superaccess/pending` returning `[...]` while the frontend read `data.prompts`).

---

## Phase 1: Typed Kotlin DTOs in `VisionBenchServer`

1. **Create `VisionBenchServer/src/main/java/com/github/serivesmejia/eocvsim/server/dto/ApiDtos.kt`**
   - Replace ad-hoc `mapOf(...)` responses with explicit `@Serializable` / Jackson-compatible `data class` DTOs for:
     - `StatusDto` (`version`, `mjpegPort`, `activePipeline`, `activePipelineIndex`, `activeSource`, `paused`, `overlay`, `buildRunning`, `fps`, `pipelineMs`, `overheadMs`)
     - `PipelineListDto` / `PipelineDto` / `PipelineActionDto`
     - `SourceListDto` / `SourceItemDto`
     - `TunableFieldDto` / `TunableValueDto`
     - `WorkspaceDto` / `WorkspaceTemplateDto` / `WorkspaceActionDto` / `WorkspaceSchemaDto`
     - `EditorFilesDto` / `EditorFileContentDto` / `EditorDiagnosticsDto` / `EditorCompletionDto` / `EditorFileHandlerDto` / `EditorFileHandlerOpenDto`
     - `SuperAccessPromptDto` / `SuperAccessPendingDto` (wrapping `{ prompts: List<SuperAccessPromptDto> }` or standardizing on a single shape)
     - `WebSocketEventDto` (typed union/payloads for `snapshot`, `status`, `pipelineChange`, `pipelineListRefresh`, `sourcesUpdated`, `workspaceUpdated`, `superAccessCheckPending`, `tunablesUpdated`, `buildStart`, `buildEnd`)

2. **Refactor Routes to Return DTOs**
   - Update `VisionBenchServer.kt`, `PipelineRoutes.kt`, `SourceRoutes.kt`, `TunerRoutes.kt`, `ConfigRoutes.kt`, `WorkspaceRoutes.kt`, and `EditorRoutes.kt` to construct and return these DTOs directly via `ctx.json(dto)`.

---

## Phase 2: Automated TypeScript Type Generation

1. **Generate `openapi.json` or Schema Manifest from Kotlin DTOs**
   - Option A (Recommended, minimal runtime footprint): Add a lightweight Gradle task or JUnit test generator in `:VisionBenchServer` using Jackson's `JsonSchemaGenerator` / Kotlin reflection over `ApiDtos.kt` (and `WebSocketEventDto`) to emit `VisionBenchServer/webapp/src/lib/generated/api-types.ts` directly.
   - Option B (Standard OpenAPI): Add `javalin-openapi` annotation/plugin support in `:VisionBenchServer` to emit `openapi.json` and run `openapi-typescript` in `VisionBenchServer/webapp` (`npm run gen:api`).

2. **Wire into Frontend**
   - Replace hand-written interfaces in `VisionBenchServer/webapp/src/lib/types.ts` with re-exports from `./generated/api-types`.
   - Centralize all `fetch(...)` calls into typed client helpers (`src/lib/api/` or `benchClient.svelte.ts`) using the generated types so `svelte-check` immediately flags any backend DTO change.

---

## Phase 3: Javalin Contract Tests & CI Enforcement

1. **Add Route Contract Tests in `VisionBenchServer/src/test/kotlin/.../ApiContractTest.kt`**
   - Use Javalin's `JavalinTest.test(...)` (or TestEngine) to hit every REST route (`/api/status`, `/api/pipelines`, `/api/sources`, `/api/tunables`, `/api/workspace`, `/api/workspace/schema`, `/api/editor/files`, `/api/editor/file-handlers`, `/api/superaccess/pending`) and assert exact JSON field names and types.

2. **Freshness Check**
   - Add a Gradle check / CI step that verifies `src/lib/generated/api-types.ts` is up to date with `ApiDtos.kt` and runs `npm --prefix VisionBenchServer/webapp run check` alongside `:VisionBenchServer:test`.
