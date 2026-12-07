## 2026-11-23T10:50:38Z
You are `android_worker_m5_1` (`teamwork_worker`), implementing **Milestone M5 Phase 2 — Tier 5 Adversarial Bug Fixes & Coverage Hardening** for `test_app_ver1`.

## Mandatory Pre-Read
1. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/ORIGINAL_REQUEST.md`
2. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/orchestrator_1/PROJECT.md`
3. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/TEST_READY.md`
4. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/android_challenger_m5_1/handoff.md`
5. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/android_challenger_m5_2/handoff.md`

## MANDATORY INTEGRITY WARNING
DO NOT CHEAT. All implementations must be genuine. DO NOT hardcode test results, create dummy/facade implementations, or circumvent the intended task. All new Tier 5 tests MUST be pure-JVM without any `android.*` / `isReturnDefaultValues` stub masking. A teamwork_auditor will independently verify your work. Integrity violations WILL be detected and your work WILL be rejected.

## Working Directory & Write Ownership
- Coordination folder: `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/android_worker_m5_1/` (write `progress.md` and `handoff.md` here ONLY).
- Project folder: `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/`
- **Production files to harden/fix**:
  - `transfer/TelemetryTransferManager.kt` (`m5_1` G1 pending-ACK tracking + G5 `transferStartClockMs > 0L` guard)
  - `ble/GattOperationQueue.kt` (`m5_1` G6 pre-initiation `op.callerCancelled` guard)
  - `ble/AndroidBleGattClient.kt` (`m5_2` G-10 always attempt `gatt.close()` in `closeSpecificGattSafely` inside `try/catch (SecurityException)`)
  - `csv/AndroidCsvExporter.kt` (`m5_2` G-03 `File.createTempFile` in `writeFlightCsvAtomically`)
  - `ui/MainViewModel.kt` (`m5_1` G2 FIFO `Mutex` + `pendingExportCount`, G4 cancel matching `loadFlightJob` in `deleteFlight`, `m5_2` G-04 clear `exportError = null, isExportError = false` in `deleteFlight` after checking `MainViewModelTest.kt` has no conflict!)
  - `ui/navigation/AppNavigation.kt` (`m5_1` G3 `BackHandler` in `FLIGHT_DETAIL` + blank-ID guard, `m5_2` G-12 `URLEncoder` instead of `android.net.Uri.encode`)
  - `ui/HomeFormatters.kt` (`m5_2` G-08 `formatTransferProgressLine` `isFinite()`, `formatPeakSpin` `abs()`, `formatPeakSpeed` `>= 0.0`, `formatPayloadDecimalKb` `Double` arithmetic)
  - `ui/charts/TelemetryCharts.kt` (`m5_2` G-01 `TelemetryCanvas` safe `coerceIn` bounds + interval X normalization, G-02 `decimateMinMax` `Long` overflow guard, G-05 `computeYAxisRange` overflow/tiny-span fix, G-06 `decimateMinMax` disjoint range empty return, G-07 `findNearestSampleIndex` all-non-finite `null` return, G-09 `zoomViewport` `1e-3` floor + zoom capability button check, G-11 `visibleIndexRange` non-finite/empty-no-margin + `0 until n` interval scan)
  - `ui/screens/HomeScreen.kt` (`m5_2` G-12 `DeviceSelectorDialog` `Rescan` checks `hasBlePermissions`)
  - `ui/screens/FlightsScreen.kt` (`m5_2` G-03 disable all CSV buttons while `exportingFlightId != null`, spinner only on active flight row)
- **Test files to integrate / strengthen**:
  - Optionally strengthen `E2eTier3PairwiseTest.kt` (`t3_14`) and `E2eTier4WorkloadsTest.kt` (`t4_04`) per `m5_1` handoff (`assertEquals(1, repo.flights.value.size)` and `startTransferIndices` after retry `TRANSFER_READY`).
  - Create `app/src/test/java/com/smartfrisbee/telemetry/e2e/E2eTier5Part1AdversarialTest.kt` integrating all 11 tests (`t5_01`–`t5_11`) from `m5_1`.
  - Create `app/src/test/java/com/smartfrisbee/telemetry/e2e/E2eTier5Part2AdversarialTest.kt` integrating all 11 hardening tests (`t5_p2_01`–`t5_p2_11`) + all 9 bug-reproducing tests (`bug_*`) from `m5_2` (20 tests total).
  - Check existing M1–M4 + E2E tests (`TelemetryChartsMathTest.kt`, `HomeFormattersTest.kt`, `E2eTier2BoundaryTest.kt`) so all 357+ tests pass with zero regressions!
- **DO NOT MODIFY** `esp32_pico_imu_telemetry.ino`, `python_telemetry_logger.py`, or `ANDROID_BLE_APP_SPEC.md`.

## Verification Command (MUST USE `flock`)
```bash
export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest lintDebug --rerun-tasks --no-daemon --console=plain
"$HOME/Android/jdks/jdk-21/bin/javap" -c -p app/build/tmp/kotlin-classes/debugUnitTest/com/smartfrisbee/telemetry/e2e/*.class | grep -E "android/" | grep -vE "androidx/lifecycle/" || echo "ZERO_ANDROID_STUB_CALLS"
sha256sum "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"
```
Expected: exit 0, `357` (`326 + 31`) tests passing (`0` failures, `0` skipped), `lintDebug` `0` errors, `ZERO_ANDROID_STUB_CALLS`, `.ino` SHA-256 == `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`.

Write `.agents/teamwork/android_worker_m5_1/handoff.md` and notify me via `send_message`.
