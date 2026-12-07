# BRIEFING — 2026-11-23T08:25:00Z

## Mission
Design the exact implementation blueprint for Milestone M1 Part 2 (`AndroidManifest.xml`, Android resources, `FileProvider`, and `MainActivity.kt` stub) for `test_app_ver1`.

## 🔒 My Identity
- Archetype: teamwork_explorer (`android_explorer_m1_2`)
- Roles: explorer
- Working directory: `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/android_explorer_m1_2`
- Original parent: `7a09b8c4-a672-4401-8a3d-6fe70e816843`
- Milestone: M1 Iteration 1 (Manifest, Permissions, Resources & MainActivity Stub)

## 🔒 Key Constraints
- Read-only investigation — do NOT implement or write app source files
- Do NOT modify `esp32_pico_imu_telemetry.ino`
- Output blueprint to `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/android_explorer_m1_2/handoff.md`

## Current Parent
- Conversation ID: `7a09b8c4-a672-4401-8a3d-6fe70e816843`
- Updated: `2026-11-23T08:25:00Z`

## Investigation State
- **Explored paths**: `ORIGINAL_REQUEST.md`, `orchestrator_1/PROJECT.md`, `teamwork_spec_miner_android_survey_1/handoff.md`, `Android App/ANDROID_BLE_APP_SPEC.md`, `teamwork_explorer_android_survey_3/handoff.md`, `android_explorer_m1_1/DISPATCH.md`
- **Key findings**:
  - `test_app_ver1` does not exist yet; `namespace` / `applicationId` is `com.smartfrisbee.telemetry`; `minSdk = 26`, `targetSdk = 35`, `compileSdk = 36`.
  - App dependencies do NOT include `appcompat` or `com.google.android.material:material`, so `themes.xml` MUST use `android:Theme.Material.Light.NoActionBar` (built into framework API 21+).
  - Omitting `android:icon` / `android:roundIcon` (or providing vector drawables) avoids `aapt2` missing-mipmap errors since no PNG launcher icons are in M1 scope.
  - `res/xml/file_paths.xml` MUST use un-namespaced `name` and `path` attributes (`FileProvider` reads attribute namespace `null`).
- **Unexplored areas**: None within M1 Part 2 scope.

## Key Decisions Made
- Omit `package` attribute in `AndroidManifest.xml` (uses `namespace` in `app/build.gradle.kts` per AGP 8+).
- Omit `android:icon` in `<application>` for M1 stub so `assembleDebug` never fails on missing `@mipmap/ic_launcher`.
- Expose `cache-path` (`exports/`), `files-path` (`exports/`), and `external-files-path` (`Download/`) in `file_paths.xml`.
- Use `parent="android:Theme.Material.Light.NoActionBar"` in `themes.xml` paired with `enableEdgeToEdge()` in `MainActivity.kt`.

## Artifact Index
- `.agents/teamwork/android_explorer_m1_2/DISPATCH.md` — Dispatch log
- `.agents/teamwork/android_explorer_m1_2/BRIEFING.md` — Situational awareness
- `.agents/teamwork/android_explorer_m1_2/progress.md` — Liveness heartbeat
- `.agents/teamwork/android_explorer_m1_2/handoff.md` — Final M1 Part 2 blueprint
