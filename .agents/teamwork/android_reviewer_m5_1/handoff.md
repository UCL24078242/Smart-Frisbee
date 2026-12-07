# Handoff Report — `android_reviewer_m5_1` (M5 Phase 2 Code & Test Review)

## Review Summary

**Verdict**: **APPROVE**

All Milestone M5 Phase 2 (`android_challenger_m5_1` `G1`–`G6` and `android_challenger_m5_2` `G-01`–`G-12`) production fixes and Tier 5 adversarial tests in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1` were independently reviewed and verified. Zero critical/major defects, zero regressions, zero integrity violations, `357/357` passing unit + E2E tests (`--rerun-tasks`), `0` lint errors, `ZERO_ANDROID_STUB_CALLS` in E2E bytecode, and untouched `esp32_pico_imu_telemetry.ino` firmware.

---

## 1. Observation

### 1.1 Independent Gradle Build, Test, and Lint Execution (Verbatim)
Executed in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`:
```bash
export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest lintDebug --rerun-tasks --no-daemon --console=plain
```
- **Result**: `BUILD SUCCESSFUL in 1m 54s`, `53 actionable tasks: 53 executed`, exit code `0`.
- **Debug APK**: `app/build/outputs/apk/debug/app-debug.apk` (`19M`, built `Nov 23 11:06`).
- **JUnit XML Summary (`app/build/test-results/testDebugUnitTest/TEST-*.xml`)**:
  ```text
  com.smartfrisbee.telemetry.ble.BlePermissionHelperTest: tests=2 errors=0 failures=0 skipped=0
  com.smartfrisbee.telemetry.ble.GattOperationQueueTest: tests=8 errors=0 failures=0 skipped=0
  com.smartfrisbee.telemetry.csv.CsvFormatterTest: tests=7 errors=0 failures=0 skipped=0
  com.smartfrisbee.telemetry.e2e.E2eTier1FeatureTest: tests=100 errors=0 failures=0 skipped=0
  com.smartfrisbee.telemetry.e2e.E2eTier2BoundaryTest: tests=100 errors=0 failures=0 skipped=0
  com.smartfrisbee.telemetry.e2e.E2eTier3PairwiseTest: tests=24 errors=0 failures=0 skipped=0
  com.smartfrisbee.telemetry.e2e.E2eTier4WorkloadsTest: tests=12 errors=0 failures=0 skipped=0
  com.smartfrisbee.telemetry.e2e.E2eTier5Part1AdversarialTest: tests=11 errors=0 failures=0 skipped=0
  com.smartfrisbee.telemetry.e2e.E2eTier5Part2AdversarialTest: tests=20 errors=0 failures=0 skipped=0
  com.smartfrisbee.telemetry.model.ModelContractsTest: tests=10 errors=0 failures=0 skipped=0
  com.smartfrisbee.telemetry.protocol.BinaryCodecTest: tests=10 errors=0 failures=0 skipped=0
  com.smartfrisbee.telemetry.protocol.FlightSummaryCalculatorTest: tests=5 errors=0 failures=0 skipped=0
  com.smartfrisbee.telemetry.storage.FileFlightRepositoryTest: tests=9 errors=0 failures=0 skipped=0
  com.smartfrisbee.telemetry.transfer.TelemetryTransferManagerTest: tests=12 errors=0 failures=0 skipped=0
  com.smartfrisbee.telemetry.ui.HomeFormattersTest: tests=8 errors=0 failures=0 skipped=0
  com.smartfrisbee.telemetry.ui.MainViewModelTest: tests=7 errors=0 failures=0 skipped=0
  com.smartfrisbee.telemetry.ui.charts.TelemetryChartsMathTest: tests=12 errors=0 failures=0 skipped=0
  TOTAL_SUITES=17 TOTAL_TESTS=357 ERRORS=0 FAILURES=0 SKIPPED=0
  ```
- **Lint Report (`app/build/reports/lint-results-debug.xml`)**:
  - `LINT_ERRORS=0 LINT_WARNINGS=8` (`OldTargetApi`, `AndroidGradlePluginVersion`, `GradleDependency` x4, `NewerVersionAvailable`, `MissingApplicationIcon`).
- **Pure-JVM Bytecode Check**:
  ```bash
  "$HOME/Android/jdks/jdk-21/bin/javap" -c -p app/build/tmp/kotlin-classes/debugUnitTest/com/smartfrisbee/telemetry/e2e/*.class | grep -E "android/" | grep -vE "androidx/lifecycle/" || echo "ZERO_ANDROID_STUB_CALLS"
  ```
  - Output: `ZERO_ANDROID_STUB_CALLS`.
- **Firmware Integrity Check**:
  ```bash
  sha256sum "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"
  ```
  - Output: `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`.

### 1.2 Production Code Verification (All 10 Modified Files)
1. `transfer/TelemetryTransferManager.kt`:
   - `pendingAckFlightId: Int?` / `pendingAckSampleCount: Int?` (`lines 104-105`) cleared on `IDLE`, `IN_FLIGHT`, `sampleCount == 0L`, or mismatched `flightId`/`sampleCount` (`lines 284-292`), preserved across BLE disconnects (`lines 250-259`), and handled via `sendAckForSavedFlight` (`lines 547-567`) from `commitCompletedBuffer` (`lines 542-544`), `handleAutoSyncCheck` (`lines 384-387`), and `handleSyncNow` (`lines 418-421`).
   - `publishUiState()` guards `transferStartClockMs > 0L` before computing `elapsedMs` (`lines 687-691`).
2. `ble/GattOperationQueue.kt`:
   - `driveStartLoop` (`lines 327-338`) checks `op.callerCancelled && activeOp === op && !op.settled` under `stateLock` prior to calling `op.initiate(op.token)`, settling failure, cancelling `fallbackTimeoutJob`, signalling `startedSignal.complete(false)`, and advancing the queue.
3. `ble/AndroidBleGattClient.kt`:
   - `closeSpecificGattSafely` (`lines 831-849`) gates only `gatt.disconnect()` on `BlePermissionHelper.hasConnectPermission(appContext)` and always attempts `gatt.close()` inside `try/catch (SecurityException)`.
4. `csv/AndroidCsvExporter.kt`:
   - `writeFlightCsvAtomically` (`lines 161-166`) calls `ensureDirectory(parentDir)` and `File.createTempFile("${safePrefix}_", ".tmp", parentDir)`.
5. `ui/MainViewModel.kt`:
   - `exportMutex = Mutex()` and `pendingExportCount: Int` (`lines 92-93`) serialize `runCsvExport` (`lines 276-336`) and `runCsvExportById` (`lines 338-411`) FIFO, preserving `isExporting = true` until `pendingExportCount == 0`.
   - `loadingFlightId: String?` (`line 91`, updated in `selectFlight`/`clearSelectedFlight`) is checked in `deleteFlight(id)` (`lines 227-246`) to cancel `loadFlightJob`, clear `isSelectedFlightLoading`/`selectedFlight`/`selectedFlightError`, and clear `exportError = null, isExportError = false` without clearing `exportStatusMessage` on prior success.
6. `ui/navigation/AppNavigation.kt`:
   - `AppRoutes.flightDetail(id)` (`lines 45-49`) enforces `require(id.isNotBlank())` and uses `URLEncoder.encode(id, "UTF-8").replace("+", "%20")` (pure-JVM testable, no `android.net.Uri`).
   - `composable(AppRoutes.FLIGHT_DETAIL)` (`lines 227-239`) registers `BackHandler(onBack = navigateBackFromDetail)` calling `viewModel.clearSelectedFlight()`. Blank ID guards present at `lines 101, 168, 183`.
7. `ui/HomeFormatters.kt`:
   - `formatPayloadDecimalKb` (`lines 76-80`) multiplies in `Double`; `formatTransferProgressLine` (`line 129`) guards `it.isFinite() && it >= 0.0`; `formatPeakSpeed` (`lines 134-137`) clamps `>= 0.0`; `formatPeakSpin` (`lines 140-144`) uses `abs(...)` and `String.format(Locale.US, "%,.0f RPM (%,.0f deg/s)", safeRpm, safeDps)`.
8. `ui/charts/TelemetryCharts.kt`:
   - `zoomViewport` (`line 217`) lowers `minSpan` floor to `1e-3`, and `TelemetryChartCard` (`lines 827-833`) disables ZoomIn when `!canZoomIn`.
   - `visibleIndexRange` (`lines 273-300`) guards `!startSec.isFinite() || !endSec.isFinite()` and returns `IntRange.EMPTY` when `!includeNeighborMargin && rawLo > rawHi`.
   - `computeYAxisRange` (`lines 333-360`) and `mapValueToY` (`lines 641-648`) compute half-scaled spans to prevent `±Infinity`/`NaN` ticks on extreme finite values (`[-1e308, 1e308]`, `Double.MAX_VALUE`) and preserve relative padding for `(0.0, 1e-6)`.
   - `decimateMinMax` (`lines 370-397`) returns `emptyList()` for disjoint `indexRange` and uses `maxBuckets.toLong() * 2L` to avoid 32-bit `Int` overflow.
   - `detectHandoverIntervalsWithFallback` (`line 460`) and `detectStaticIntervals` (`lines 479, 485`) restrict scans to `0 until n`.
   - `findNearestSampleIndex` (`lines 535-551`) returns `null` when all `timesSec` values are non-finite.
   - `TelemetryCanvas` (`lines 1323, 1354, 1373-1391`) clamps `maxTextY`/`maxTextX` against lower bounds and normalizes `min(rawX1, rawX2)` / `max(rawX1, rawX2)` for shading bands.
9. `ui/screens/HomeScreen.kt`:
   - `DeviceSelectorDialog` `onRescan` (`lines 263-269`) gates `onStartScan()` on `hasBlePermissions`, falling back to `onRequestBlePermissions()`.
10. `ui/screens/FlightsScreen.kt`:
    - `FlightHistoryCard` (`lines 140-141, 187-188, 225-244`) disables all CSV buttons when `exportingFlightId != null` (`isAnyExportInFlight`) while displaying the spinner only on the active row (`isExportingThisFlight`).

### 1.3 E2E Test Verification (All 4 Files)
- `E2eTier3PairwiseTest.kt` (`t3_14`, `lines 631-665`): Emits repeated `TRANSFER_READY` after `ACK_FLIGHT` failure and asserts `startTransferIndices() == listOf(0L)`, `ackedFlightIds().size == 2` (per `E2eTestHarness.kt:237` which logs attempted commands before `failWriteControlWith`), and `repo.flights.value.size == 1`.
- `E2eTier4WorkloadsTest.kt` (`t4_04`, `lines 287-339`): Asserts `ackAttempts == 2`, `startTransferIndices() == listOf(0L, 105L)`, `repo.flights.value.size == 1`, `DiscState.IDLE`, `lastError == null`, and 210-sample CSV integrity after retry.
- `E2eTier5Part1AdversarialTest.kt` (11 tests `t5_01`–`t5_11`): Strong, non-tautological pure-JVM tests verifying `G1`–`G11` against real production classes.
- `E2eTier5Part2AdversarialTest.kt` (20 tests: `t5_p2_01`–`t5_p2_11` + 9 `bug_*` regressions): Strong, non-tautological pure-JVM tests verifying `G-01`–`G-12` against real production classes.

---

## 2. Logic Chain

### Gap Coverage & Race Audit
1. **Protocol & Transfer Integrity (`G1`, `G5`, `G-08`)**:
   - Because `TelemetryTransferManager` processes all `Event`s sequentially inside a single `eventChannel` actor coroutine (`TelemetryTransferManager.kt:133-136`), `sendAckForSavedFlight`, `handleStatusPacket`, `handleConnectionChanged`, and `handleSyncNow` cannot race with each other.
   - `activeBuffer` and `partial_transfer.bin` are cleared only after `flightRepository.saveFlight(...)` succeeds (`lines 539-543`), and `pendingAckFlightId`/`pendingAckSampleCount` remain intact across `ACK_FLIGHT` failure and BLE disconnect until the disc confirms `IDLE`, `IN_FLIGHT`, `sampleCount == 0`, or a new flight. Thus neither duplicate saves nor PSRAM data loss can occur.
2. **BLE Queue & Teardown (`G6`, `G-10`)**:
   - In `GattOperationQueue.driveStartLoop`, re-checking `op.callerCancelled && activeOp === op && !op.settled` inside `synchronized(stateLock)` immediately before `op.initiate(op.token)` closes the pre-initiation cancellation TOCTOU window (`G6`) without holding `stateLock` across hardware `initiate` calls.
   - In `AndroidBleGattClient.closeSpecificGattSafely`, decoupling `gatt.close()` from `hasConnectPermission` prevents `BluetoothGatt` `clientIf` leaks if `BLUETOOTH_CONNECT` is revoked mid-session (`G-10`).
3. **ViewModel & Navigation State Isolation (`G2`, `G3`, `G4`, `G-03`, `G-04`, `G-12`)**:
   - `MainViewModel` runs on `viewModelScope` (single-threaded Main dispatcher), `exportMutex` guarantees strict FIFO export completion while `pendingExportCount` holds `isExporting = true` until the final queued export completes, and `FlightsScreen` disables all CSV buttons while `exportingFlightId != null`.
   - `deleteFlight` cancels matching `loadFlightJob` (`loadingFlightId == id`) and clears `exportError` without clearing successful `exportStatusMessage` (`t3_09` + `bug_viewModel_deleteFlightClearsStaleExportErrorForFlightsScreenBanner` both hold).
   - `AppNavigation` registers `BackHandler` on `FLIGHT_DETAIL` sharing `navigateBackFromDetail` with `FlightDetailScreen(onBack)`, clears `exportStatusMessage` before navigating into `FLIGHT_DETAIL`, and uses RFC-3986 `%20`-safe `URLEncoder` for pure-JVM route testability.
4. **Chart Math, Canvas Bounds & Formatters (`G-01`, `G-02`, `G-05`–`G-09`, `G-11`)**:
   - Half-scaled arithmetic in `computeYAxisRange`/`mapValueToY`, `Long` multiplication in `decimateMinMax`, early disjoint-range return, non-finite `findNearestSampleIndex` null return, `minSpan = 1e-3` + `canZoomIn` button gating, `coerceAtLeast` guards on `maxTextY`/`maxTextX`, and `min`/`max` normalization on shading bands resolve every identified numerical and Compose canvas crash vector.
5. **Integrity Check**:
   - Verified no hardcoded test outputs, no facade/dummy implementations, no `android.*` stub calls in `e2e/*.class`, and `.ino` SHA-256 unchanged.

### Adversarial Challenge Notes
- **Minor UX observation (non-blocking)**: In `ExportScreen.kt:213-227`, the `CircularProgressIndicator` inside `Save to Downloads` triggers on `isExporting` even when `Share CSV` initiated the export (also noted in `m5_2` `G-12`). Functional safety is unaffected because both buttons are disabled while `isExporting == true`.
- **Confinement assumption**: `pendingExportCount++` in `MainViewModel.runCsvExport` / `runCsvExportById` precedes `viewModelScope.launch`, which assumes callers invoke ViewModel UI methods on the Main thread (standard for Android `ViewModel` + Compose).

---

## 3. Caveats

- **Android Runtime / UI Execution**: Live Android `BluetoothGatt` callbacks (`AndroidBleGattClient`), `MediaStore` / `FileProvider` intents (`AndroidCsvExporter`), and Compose UI layout/gestures (`TelemetryCanvas`, `BackHandler`, `DeviceSelectorDialog`, `FlightsScreen`) are verified via compilation, `lintDebug` (`0` errors), static inspection, and pure-JVM logic/ViewModel tests; no physical device or Robolectric UI instrumentation was run in this workspace.
- **Timing-Dependent Thread Interleaving**: `GattOperationQueue`'s pre-initiation `op.callerCancelled` guard (`G6`) closes a cross-thread TOCTOU window verified by concurrency/lock inspection plus deterministic queue tests (`t5_09` and `GattOperationQueueTest`).

---

## 4. Conclusion

**VERDICT: APPROVE**

All `G1`–`G6` (`m5_1`) and `G-01`–`G-12` (`m5_2`) gaps within Milestone M5 Phase 2 scope are genuinely and cleanly fixed, `E2eTier3PairwiseTest.t3_14` and `E2eTier4WorkloadsTest.t4_04` are properly strengthened, `E2eTier5Part1AdversarialTest` (`11` tests) and `E2eTier5Part2AdversarialTest` (`20` tests) pass with non-tautological pure-JVM assertions, `357/357` total tests pass (`--rerun-tasks`), `lintDebug` reports `0` errors, `assembleDebug` builds cleanly, and `esp32_pico_imu_telemetry.ino` is untouched.

---

## 5. Verification Method

Run in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`:
```bash
export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest lintDebug --rerun-tasks --no-daemon --console=plain
"$HOME/Android/jdks/jdk-21/bin/javap" -c -p app/build/tmp/kotlin-classes/debugUnitTest/com/smartfrisbee/telemetry/e2e/*.class | grep -E "android/" | grep -vE "androidx/lifecycle/" || echo "ZERO_ANDROID_STUB_CALLS"
sha256sum "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"
```
**Invalidation conditions**: Any failure/error/skip across the `357` tests (`17` suites), any `lintDebug` error, any non-`androidx/lifecycle/` `android/` reference in `e2e/*.class`, or any modification to `esp32_pico_imu_telemetry.ino` (`c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`).
