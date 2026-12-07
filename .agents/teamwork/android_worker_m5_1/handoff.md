# Handoff Report — `android_worker_m5_1` (Milestone M5 Phase 2 — Tier 5 Adversarial Bug Fixes & Coverage Hardening)

## 1. Observation

### 1.1 Pre-Modification Checks
- Verified `MainViewModelTest.kt:375-378` asserts `assertNull(afterDelete.exportStatusMessage)` and `assertNull(afterDelete.exportError)` after `deleteFlight(f1.id)`, while `E2eTier3PairwiseTest.kt:445-451` (`t3_09`) asserts `assertEquals(exportMsgAfterM2, vm.uiState.value.exportStatusMessage)` after deleting an unrelated flight following a successful export. Clearing only `exportError = null, isExportError = false` in `MainViewModel.deleteFlight` has zero conflict with either existing test.
- Verified `E2eTier2BoundaryTest.kt:1856-1857` checks `maxZoomed.visibleSpanSec >= 0.2 - 1e-6` on a `10.0 s` domain, where `max(1e-3, 10.0 / 50.0) = 0.2`, remaining compatible with lowering the `zoomViewport` floor from `0.1` to `1e-3`.

### 1.2 Production Changes Applied (10 Files)
All paths relative to `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/`:

1. `transfer/TelemetryTransferManager.kt`:
   - **G1 (`m5_1`)**: Added `pendingAckFlightId: Int?` and `pendingAckSampleCount: Int?` (`lines 104-105`), cleared in `handleStatusPacket` on `IDLE`, `IN_FLIGHT`, `sampleCount == 0L`, or mismatched `flightId`/`sampleCount` (`lines 284-292`), and intentionally preserved across BLE disconnects. Extracted `sendAckForSavedFlight(flightId, sampleCount)` (`lines 547-566`), invoked after clearing `activeBuffer` and partial buffer in `commitCompletedBuffer` (`lines 542-544`), and retried directly in `handleAutoSyncCheck` (`lines 374-377`) and `handleSyncNow` (`lines 403-406`) without re-downloading or duplicating local saves.
   - **G5 (`m5_1`)**: Guarded `elapsedMs` in `publishUiState()` with `if (transferStartClockMs > 0L) (clockMs() - transferStartClockMs).coerceAtLeast(0L) else 0L` (`lines 676-680`).
2. `ble/GattOperationQueue.kt`:
   - **G6 (`m5_1`)**: Added synchronized pre-initiation `op.callerCancelled && activeOp === op && !op.settled` guard at the top of `driveStartLoop` (`lines 327-338`) so cancelled queued ops never invoke `op.initiate(op.token)` on hardware.
3. `ble/AndroidBleGattClient.kt`:
   - **G-10 (`m5_2`)**: Updated `closeSpecificGattSafely` (`lines 832-850`) to gate only `gatt.disconnect()` on `BlePermissionHelper.hasConnectPermission(appContext)` and always attempt `gatt.close()` inside `try/catch (SecurityException)`.
4. `csv/AndroidCsvExporter.kt`:
   - **G-03 (`m5_2`)**: Updated `writeFlightCsvAtomically` (`lines 161-166`) to call `ensureDirectory(parentDir)` and `File.createTempFile("${safePrefix}_", ".tmp", parentDir)`.
5. `ui/MainViewModel.kt`:
   - **G2 (`m5_1`) & G-03 (`m5_2`)**: Added `exportMutex = Mutex()` and `pendingExportCount` (`lines 92-93`); updated `runCsvExport` and `runCsvExportById` (`lines 266-399`) to serialize exports FIFO under `exportMutex.withLock` and keep `isExporting = true` until `pendingExportCount == 0`.
   - **G4 (`m5_1`)**: Added `loadingFlightId: String?` (`line 91`) tracked in `selectFlight`/`clearSelectedFlight`; in `deleteFlight(id)` on success (`lines 225-248`), cancelled matching `loadFlightJob`, reset `loadingFlightId`, and cleared `isSelectedFlightLoading`, `selectedFlight`, and `selectedFlightError` when deleting the loading/selected flight.
   - **G-04 (`m5_2`)**: Cleared `exportError = null, isExportError = false` in `deleteFlight(id)` success state update (`lines 245-246`).
6. `ui/navigation/AppNavigation.kt`:
   - **G3 (`m5_1`)**: Registered `BackHandler(onBack = navigateBackFromDetail)` inside `composable(AppRoutes.FLIGHT_DETAIL)` (`lines 221-233`), sharing `navigateBackFromDetail` with `FlightDetailScreen(onBack = ...)` so system Back calls `viewModel.clearSelectedFlight()`; guarded `saved.id.isNotBlank()` / `id.isNotBlank()` before `navController.navigate(...)` (`lines 101, 165, 178`).
   - **G-12 (`m5_2`)**: Replaced `android.net.Uri.encode` with `java.net.URLEncoder.encode(id, "UTF-8").replace("+", "%20")` plus `require(id.isNotBlank())` in `AppRoutes.flightDetail` (`lines 42-46`).
7. `ui/HomeFormatters.kt`:
   - **G-08 (`m5_2`)**: Updated `formatPayloadDecimalKb` (`lines 76-79`) to multiply in `Double`; updated `formatTransferProgressLine` (`line 128`) to guard `throughputKbPerSec.let { if (it.isFinite() && it >= 0.0) it else 0.0 }`; updated `formatPeakSpeed` (`lines 134-135`) to require `>= 0.0`; updated `formatPeakSpin` (`lines 140-142`) to use `abs(...)` and `String.format(Locale.US, "%,.0f RPM (%,.0f deg/s)", safeRpm, safeDps)`.
8. `ui/charts/TelemetryCharts.kt`:
   - **G-09 (`m5_2`)**: Lowered `zoomViewport` `minSpan` floor from `0.1` to `1e-3` (`line 217`) and gated ZoomIn `IconButton` on `canZoomIn` (`lines 827-833`).
   - **G-11 (`m5_2`)**: Updated `visibleIndexRange` (`lines 272-298`) to return `IntRange.EMPTY` on non-finite bounds or when `!includeNeighborMargin && rawLo > rawHi`; restricted `detectHandoverIntervalsWithFallback` and `detectStaticIntervals` flag/motion scans to `0 until n` (`lines 422-455`).
   - **G-05 (`m5_2`)**: Updated `computeYAxisRange` (`lines 321-351`) and `mapValueToY` (`lines 595-603`) to avoid overflow on extreme finite doubles (`[-1e308, 1e308]`, `Double.MAX_VALUE`) and preserve relative padding for tiny positive spans `(0.0, 1e-6)`.
   - **G-02 & G-06 (`m5_2`)**: Updated `decimateMinMax` (`lines 347-370`) to return `emptyList()` for disjoint `indexRange` and compute `maxPassThrough = maxBuckets.toLong() * 2L` without 32-bit `Int` overflow.
   - **G-07 (`m5_2`)**: Updated `findNearestSampleIndex` (`lines 490-510`) to return `null` when all timestamps are non-finite.
   - **G-01 & G-11 (`m5_2`)**: Clamped `maxTextY` (`line 1323`) and `maxTextX` (`line 1352`) in `TelemetryCanvas` so `coerceIn` never sees an inverted range on small canvases, and normalized `min(rawX1, rawX2)` / `max(rawX1, rawX2)` for `staticIntervals` and `handoverIntervals` shading (`lines 1369-1391`).
9. `ui/screens/HomeScreen.kt`:
   - **G-12 (`m5_2`)**: Updated `DeviceSelectorDialog` `onRescan` (`lines 263-269`) to call `onStartScan()` only if `hasBlePermissions`, otherwise `onRequestBlePermissions()`.
10. `ui/screens/FlightsScreen.kt`:
    - **G-03 (`m5_2`)**: Split `isExporting` into `isExportingThisFlight` and `isAnyExportInFlight` (`lines 140-141, 185-186, 223-226`) so all CSV buttons disable whenever `exportingFlightId != null` while only the active row displays the spinner.

### 1.3 Test Additions & Strengthening
- Strengthened `E2eTier3PairwiseTest.kt` (`t3_14`, `lines 655-662`) to emit a second `TRANSFER_READY` after `ACK_FLIGHT` failure and assert `startTransferIndices() == listOf(0L)`, `ackedFlightIds().size == 2`, and `repo.flights.value.size == 1`.
- Strengthened `E2eTier4WorkloadsTest.kt` (`t4_04`, `lines 329-330`) to assert `startTransferIndices() == listOf(0L, 105L)` and `repo.flights.value.size == 1` after the retry `TRANSFER_READY`.
- Created `app/src/test/java/com/smartfrisbee/telemetry/e2e/E2eTier5Part1AdversarialTest.kt` (11 tests `t5_01`–`t5_11` from `android_challenger_m5_1`).
- Created `app/src/test/java/com/smartfrisbee/telemetry/e2e/E2eTier5Part2AdversarialTest.kt` (20 tests: `t5_p2_01`–`t5_p2_11` + 9 `bug_*` regression tests from `android_challenger_m5_2`).

### 1.4 Verification Outputs (Verbatim)
- Gradle build, test, and lint command (`flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest lintDebug --rerun-tasks --no-daemon --console=plain`):
  - `BUILD SUCCESSFUL in 1m 50s`, `53 actionable tasks: 53 executed`, exit code `0`.
- JUnit XML summary across all 17 suites:
  - `TOTAL_SUITES=17 TOTAL_TESTS=357 ERRORS=0 FAILURES=0 SKIPPED=0`
  - `com.smartfrisbee.telemetry.e2e.E2eTier5Part1AdversarialTest: tests=11 errors=0 failures=0 skipped=0`
  - `com.smartfrisbee.telemetry.e2e.E2eTier5Part2AdversarialTest: tests=20 errors=0 failures=0 skipped=0`
- Lint report (`app/build/reports/lint-results-debug.xml`):
  - `LINT_ERRORS=0`, `LINT_WARNINGS=8`
- Bytecode pure-JVM check (`javap -c -p app/build/tmp/kotlin-classes/debugUnitTest/com/smartfrisbee/telemetry/e2e/*.class | grep -E "android/" | grep -vE "androidx/lifecycle/"`):
  - Output: `ZERO_ANDROID_STUB_CALLS`
- Firmware `.ino` SHA-256:
  - `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada  /home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino`

---

## 2. Logic Chain
1. Because `TelemetryTransferManager` now tracks `pendingAckFlightId` / `pendingAckSampleCount` across `ACK_FLIGHT` write failures and BLE reconnects until the disc transitions to `IDLE`, `IN_FLIGHT`, `sampleCount == 0`, or a different flight/count, subsequent `TRANSFER_READY` notifications and manual `syncNow()` calls retry `ACK_FLIGHT` directly without re-downloading (`t5_01`, `t3_14`, `t4_04` pass).
2. Serializing `MainViewModel` exports with a FIFO `Mutex` and `pendingExportCount`, cancelling matching `loadFlightJob` on `deleteFlight`, and clearing `exportError` on delete eliminates export state corruption, deleted-flight resurrection, and stale error masking (`t5_02`, `t5_03`, `t1_f20_05`, `t3_09`, and `bug_viewModel_*` pass).
3. Hardening `TelemetryChartMath`, `TelemetryCanvas`, `HomeFormatters`, `AppNavigation`, `HomeScreen`, `FlightsScreen`, `AndroidCsvExporter`, `AndroidBleGattClient`, `TelemetryTransferManager.publishUiState()`, and `GattOperationQueue.driveStartLoop()` resolves all Part 1 and Part 2 adversarial findings (`357/357` tests pass with `0` lint errors and `ZERO_ANDROID_STUB_CALLS`).

---

## 3. Caveats
- Compose UI rendering/layout (`TelemetryCanvas`, `HomeScreen`, `FlightsScreen`, `AppNavigation` `BackHandler`), `AndroidBleGattClient.closeSpecificGattSafely`, and `AndroidCsvExporter.writeFlightCsvAtomically` require an Android runtime / instrumented environment for live execution and were verified here via compilation, `lintDebug`, source inspection (`t5_05`), and pure-JVM logic/ViewModel coverage.
- `GattOperationQueue`'s pre-initiation `op.callerCancelled` guard (`G6`) is timing-dependent across threads and was verified by code inspection plus `t5_09` and all 8 `GattOperationQueueTest` cases.

---

## 4. Conclusion
Milestone M5 Phase 2 is **COMPLETE**. All Part 1 (`G1`–`G6`) and Part 2 (`G-01`–`G-12`) fixes requested in the dispatch are implemented genuinely, `E2eTier3PairwiseTest.t3_14` and `E2eTier4WorkloadsTest.t4_04` are strengthened, and all `357` unit + E2E tests (`90` M1–M4 + `236` E2E Tiers 1–4 + `31` Tier 5 adversarial tests) pass with `0` lint errors, `ZERO_ANDROID_STUB_CALLS`, and untouched `.ino` firmware.

---

## 5. Verification Method
Run:
```bash
export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest lintDebug --rerun-tasks --no-daemon --console=plain
"$HOME/Android/jdks/jdk-21/bin/javap" -c -p app/build/tmp/kotlin-classes/debugUnitTest/com/smartfrisbee/telemetry/e2e/*.class | grep -E "android/" | grep -vE "androidx/lifecycle/" || echo "ZERO_ANDROID_STUB_CALLS"
sha256sum "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"
```
**Invalidation conditions**: Any test failure/skip across the `357` tests, any `lintDebug` error, any non-`androidx/lifecycle/` `android/` reference in `e2e/*.class`, or any change to `.ino` SHA-256 (`c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`).
