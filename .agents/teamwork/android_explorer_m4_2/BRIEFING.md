# BRIEFING — 2026-11-23T09:21:00Z

## Mission
Design exact Jetpack Compose implementation blueprint for HomeScreen (Screen 1), FlightsScreen, ExportScreen, and pure-Kotlin formatting helpers + unit tests for Milestone M4 Iteration 1.

## 🔒 My Identity
- Archetype: teamwork_explorer
- Roles: investigation, synthesis
- Working directory: /home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/android_explorer_m4_2
- Original parent: 7a09b8c4-a672-4401-8a3d-6fe70e816843
- Milestone: M4 Iteration 1

## 🔒 Key Constraints
- Read-only investigation — do NOT modify app source files
- Write blueprint to /home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/android_explorer_m4_2/handoff.md
- Notify 7a09b8c4-a672-4401-8a3d-6fe70e816843 when complete

## Current Parent
- Conversation ID: 7a09b8c4-a672-4401-8a3d-6fe70e816843
- Updated: 2026-11-23T09:21:00Z

## Investigation State
- **Explored paths**:
  - `.agents/teamwork/ORIGINAL_REQUEST.md`, `orchestrator_1/PROJECT.md`, `Android App/ANDROID_BLE_APP_SPEC.md`
  - `app/build.gradle.kts`, `AndroidManifest.xml`, `res/values/strings.xml`, `res/values/themes.xml`, `res/xml/file_paths.xml`
  - `model/*`, `transfer/TelemetryTransferManager.kt`, `csv/CsvFormatter.kt`, `csv/AndroidCsvExporter.kt`, `ble/BlePermissionHelper.kt`, `ble/AndroidBleGattClient.kt`, `protocol/FlightSummaryCalculator.kt`, `storage/FileFlightRepository.kt`, `MainActivity.kt`
  - `test/.../csv/CsvFormatterTest.kt`, `test/.../ble/BlePermissionHelperTest.kt`
- **Key findings**:
  - `TransferUiState` already computes `staticWaitProgressFraction`, `isStaticControlAllowed`, `isManualSyncAllowed`, `transferProgress`, `partialBufferedCount`, `lastError`, `statusMessage`.
  - `BleUuids.TELEMETRY_SAMPLE_BYTES = 32`; `TransferProgress.throughputKbPerSec = bytesPerSecond / 1000.0` (decimal KB/s).
  - `CsvFormatter` already provides `CSV_HEADER` (15 cols) and `defaultFileName(...)`; `AndroidCsvExporter` implements `CsvExportPort`.
  - `strings.xml` already has `app_name`, `ble_permission_rationale`, `location_permission_rationale`, `csv_share_chooser_title`.
  - `compose-bom:2026.06.01`, `material3`, `material-icons-extended`, `lifecycle-runtime-compose:2.10.0`, `activity-compose:1.13.0` are configured.
- **Unexplored areas**: None within M4 Iteration 1 Screen 1 / Flights / Export scope.

## Key Decisions Made
- Design stateless screen composables taking existing `TransferUiState`, `DiscoveredBleDevice`, `SavedFlightMeta`, `CsvExportResult` + callbacks so they integrate cleanly with `MainViewModel` / `AppNavigation`.
- Extract all Locale.US formatting, decimal KB math, RSSI/banner formatting, and disc state badge mapping into pure-Kotlin `ui/HomeFormatters.kt` with JVM unit tests in `ui/HomeFormattersTest.kt`.

## Artifact Index
- DISPATCH.md — incoming dispatch log
- BRIEFING.md — working memory
- progress.md — heartbeat tracker
- handoff.md — full implementation blueprint (next)
