# BRIEFING — 2026-11-23T10:49:00Z

## Mission
Perform white-box adversarial test-coverage audit (Milestone M5 Phase 2 Part 1) across core model, protocol, csv, storage, ble queue, transfer, ViewModel, and navigation files, producing a Gap Report, Recommended Production Bug Fixes, and concrete pure-JVM Tier 5 `@Test` cases.

## 🔒 My Identity
- Archetype: teamwork_challenger
- Roles: critic, specialist
- Working directory: /home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/android_challenger_m5_1
- Original parent: 7a09b8c4-a672-4401-8a3d-6fe70e816843
- Milestone: M5 Phase 2 (Tier 5 Part 1)
- Instance: 1 of 2

## 🔒 Key Constraints
- Review-only — do NOT modify `app/src/main/**` or `app/src/test/**` directly
- Clean up any temporary `/tmp` probes if run
- Empirical verification: run tests/probes directly (never trust unverified claims)
- Zero Android `Stub!` / `isReturnDefaultValues` masking in Tier 5 JUnit tests
- Keep `esp32_pico_imu_telemetry.ino` untouched

## Current Parent
- Conversation ID: 7a09b8c4-a672-4401-8a3d-6fe70e816843
- Updated: 2026-11-23T10:49:00Z

## Review Scope
- **Files to review**: `model/*.kt`, `protocol/*.kt`, `csv/CsvFormatter.kt`, `storage/FileFlightRepository.kt`, `ble/GattOperationQueue.kt`, `transfer/TelemetryTransferManager.kt`, `ui/MainViewModel.kt`, `ui/navigation/AppNavigation.kt`, plus all unit & E2E tests
- **Interface contracts**: `.agents/teamwork/orchestrator_1/PROJECT.md`, `Android App/ANDROID_BLE_APP_SPEC.md`, `Code/esp32_pico_imu_telemetry/python_telemetry_logger.py`
- **Review criteria**: Untested branches, race conditions, error paths, state-corruption bugs, unsigned edge values, empirical test reproduction

## Attack Surface
- **Hypotheses tested**: `ACK_FLIGHT` retry duplicate download (`TelemetryTransferManager:523-537`), overlapping CSV exports (`MainViewModel:254-357`), `selectFlight` vs `deleteFlight` race (`MainViewModel:166-235`), restored partial `TRANSFERRING` elapsedMs (`TelemetryTransferManager:657-674`), `GattOperationQueue` pre-initiation cancellation race (`323-391`), `AppNavigation` system back without `clearSelectedFlight()`, `BinaryCodec` `ByteBuffer` guards, `FileFlightRepository` >256 partial flush & corrupt headers.
- **Vulnerabilities found**: 6 confirmed bugs (1 CRITICAL/HIGH duplicate-flight re-download on `ACK_FLIGHT` failure, 2 HIGH in `MainViewModel` export race & `AppNavigation` missing `BackHandler`, 3 MEDIUM in `MainViewModel` delete/select race, `TelemetryTransferManager` epoch `elapsedMs`, and `GattOperationQueue` pre-init cancellation race) + 6 coverage gap areas.
- **Untested angles**: Live Android Compose UI runtime (`HomeScreen`/`FlightDetailScreen` rendering) and hardware `BluetoothGatt` callbacks (`AndroidBleGattClient` — Part 2 scope).

## Key Decisions Made
- Proposed `Mutex` + `pendingExportCount` serialization in `MainViewModel` (rather than dropping/cancelling 2nd export) so `E2eTier1FeatureTest.t1_f20_05` remains valid while eliminating overlapping-export clobbering.
- Kept proposed JUnit `@Test` cases 100% pure-JVM and deterministic (no Android `Stub!` calls, no flaky `Thread.sleep` race loops).

## Artifact Index
- `.agents/teamwork/android_challenger_m5_1/DISPATCH.md` — Dispatch log
- `.agents/teamwork/android_challenger_m5_1/progress.md` — Liveness heartbeat
- `.agents/teamwork/android_challenger_m5_1/handoff.md` — Final 5-component handoff report + Gap Report + Fixes + Tier 5 tests
