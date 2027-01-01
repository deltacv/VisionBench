# Implementation Plan: Automatic SBOM & License Reporting

## Goal

Generate an automated, reproducible **Software Bill of Materials (SBOM)** in **CycloneDX** format (including all transitive dependencies and license metadata) covering:

1. **JVM / Gradle modules** (`:Common`, `:FtcVision`, `:TeamCode`, `:VisionBenchCore`, `:VisionBenchDesktop`, `:VisionBenchServer`)
2. **Webapp frontend** (`VisionBenchServer/webapp` npm dependencies)
3. **CI / Release automation** in `.github/workflows/build_ci.yml`

---

## Scope & Architecture

| Ecosystem | Tooling | Output |
| --- | --- | --- |
| Gradle (Java / Kotlin) | `org.cyclonedx.bom` Gradle plugin | `build/reports/bom.json` / `bom.xml` |
| Gradle (Human-readable summary, optional) | `com.github.jk1.dependency-license-report` | `build/reports/dependency-license/` |
| Webapp (`npm`) | `@cyclonedx/cyclonedx-npm` | `VisionBenchServer/webapp/build/sbom-webapp.json` |
| Combined / Release | `cyclonedx-cli merge` (or separate artifacts) | `sbom-visionbench.json` |

---

## Phase 1 — Gradle SBOM Configuration

- **File:** `build.gradle` (root)
- **Changes:**
  1. Add `id "org.cyclonedx.bom"` to the root `plugins {}` block (verify compatibility with Gradle 9.1.0 and Java 25).
  2. Configure the `cyclonedxBom` task:
     - `includeConfigs = ["runtimeClasspath"]` (covers runtime + transitive dependencies shipped in `shadowJar`, excluding test-only tooling).
     - `skipConfigs = ["compileClasspath", "testCompileClasspath", "testRuntimeClasspath"]` (or keep `runtimeClasspath` scoped per executable module).
     - `projectType = "application"`
     - `schemaVersion = "1.5"` (or `"1.6"`, supported by CycloneDX tooling)
     - `outputFormat = "json"` (and/or `"all"` for JSON + XML)
     - `includeLicenseText = false` (keeps SBOM size manageable while preserving SPDX license IDs/URLs).
  3. Optionally add `com.github.jk1.dependency-license-report` (`generateLicenseReport`) if a human-readable HTML/Markdown/JSON `THIRD-PARTY-NOTICES` summary is desired alongside the CycloneDX SBOM.

### Special Cases to Handle in Gradle
- **Platform-specific native dependencies (`wpilibNatives`, `skikoRuntimeArtifacts`)**:
  - `cyclonedxBom` resolves dependencies for the current build platform (`winx86-64`, `linuxx86-64`, `linuxarm64`, `osxuniversal`). In CI, either generate per-OS SBOM artifacts or document that each release artifact's SBOM reflects its target platform's native libraries.
- **Dependencies without POM `<licenses>` metadata**:
  - `VisionGraphPlugin-*.jar` (downloaded by `downloadPaperVisionPlugin` in `VisionBenchDesktop/build.gradle` as an embedded resource rather than a Maven coordinate) will not appear in Gradle's Maven dependency graph unless explicitly recorded or merged from `EasyVision/VisionBenchPlugin`'s own SBOM.
  - Any third-party Maven dependency missing `<licenses>` in its POM can be supplemented via a small license override map or `normalize` step.

---

## Phase 2 — Webapp (`npm`) SBOM Configuration

- **Files:**
  - `VisionBenchServer/webapp/package.json`
  - `VisionBenchServer/webapp/package-lock.json` (must stay in sync)
- **Changes:**
  1. Add `@cyclonedx/cyclonedx-npm` as a `devDependency` (or invoke via `npx @cyclonedx/cyclonedx-npm`).
  2. Add an npm script in `VisionBenchServer/webapp/package.json`:
     ```json
     "sbom": "cyclonedx-npm --omit dev --output-format JSON --output-file sbom-webapp.json"
     ```
     - `--omit dev` ensures only runtime/bundled frontend dependencies (Svelte, Monaco, Tailwind runtime assets, etc.) are included.
  3. Ignore generated `sbom-webapp.json` (and Gradle `build/reports/bom.*`) in `.gitignore` so local generation doesn't dirty the working tree.

---

## Phase 3 — Unified Task & CI Integration

- **Files:**
  - `build.gradle`
  - `.github/workflows/build_ci.yml`
  - `.gitignore`
- **Changes:**
  1. Add a convenience Gradle task (e.g., `generateSbom`) that runs `cyclonedxBom` and triggers `npm --prefix VisionBenchServer/webapp run sbom`.
  2. In `.github/workflows/build_ci.yml`:
     - Run SBOM generation during `release` / `dev_release` jobs (or in a dedicated step after `build shadowJar`).
     - Optionally merge `bom.json` + `sbom-webapp.json` using CycloneDX CLI (`cyclonedx merge`) into a single `VisionBench-<version>-sbom.json`.
     - Upload the SBOM JSON (and optional `THIRD-PARTY-NOTICES`) via `actions/upload-artifact@v4` and attach it to GitHub Releases on `v*` tags.

---

## Verification Plan

1. **Gradle SBOM:**
   - Run `./gradlew cyclonedxBom` and inspect `build/reports/bom.json` to confirm all subprojects (`Common`, `FtcVision`, `VisionBenchCore`, `VisionBenchDesktop`, `VisionBenchServer`) and transitive libraries (OpenCV, WPILib, Skiko, Javalin, Koin, Jackson, ECJ, etc.) appear with versions and licenses.
2. **Webapp SBOM:**
   - Run `npm --prefix VisionBenchServer/webapp run sbom` and verify `sbom-webapp.json` lists all production npm packages and SPDX license IDs.
3. **License Completeness Audit:**
   - Check generated SBOM(s) for entries missing `licenses` (`jq` / script check) and add explicit overrides or `VisionGraphPlugin` attribution if needed.
