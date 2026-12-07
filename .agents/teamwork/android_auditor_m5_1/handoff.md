# Handoff Report — `android_auditor_m5_1` (Milestone M5 Phase 2 Forensic Integrity Audit)

## Forensic Audit Report

**Work Product**: `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1` (Milestone M5 Phase 2 — Tier 5 Adversarial Bug Fixes & Coverage Hardening)
**Profile**: General Project (Integrity mode from `ORIGINAL_REQUEST.md`: `development`)
**Verdict**: **CLEAN**

### Phase Results
- **Check 1 — Production Code Authenticity**: **PASS** — Inspected all 10 modified production files plus `BleUuids.kt`, `BinaryCodec.kt`, `ControlCommand.kt`, `CsvFormatter.kt`, `AndroidManifest.xml`, and `file_paths.xml`. Genuine state-machine, concurrency, math, permission, navigation, and formatting logic throughout; zero hardcoded test fixtures, dummy/facade implementations, or protocol/UUID/CSV/permission tampering.
- **Check 2 — Test Suite Integrity & Anti-Tautology**: **PASS** — Inspected `E2eTier5Part1AdversarialTest.kt` (11 tests), `E2eTier5Part2AdversarialTest.kt` (20 tests), `E2eTier3PairwiseTest.kt` (`t3_14`), `E2eTier4WorkloadsTest.kt` (`t4_04`), and `E2eTestHarness.kt`. Zero `@Ignore`, `Assume`, reflection (`getDeclaredField`/`getDeclaredMethod`/`setAccessible`), or mocked-out core logic. `t5_05` genuinely inspects real `AppNavigation.kt` source for `BackHandler` wiring and verifies `AppRoutes.flightDetail` encoding/validation.
- **Check 3 — Fresh Build/Test/Lint & Bytecode Android Stub Audit (`ZERO_ANDROID_STUB_CALLS`)**: **PASS** — Fresh `--rerun-tasks` execution succeeded (`BUILD SUCCESSFUL in 2m 38s`, `53 actionable tasks: 53 executed`, exit code `0`); `TOTAL_SUITES=17 TOTAL_TESTS=357 ERRORS=0 FAILURES=0 SKIPPED=0`; `LINT_ERRORS=0 LINT_WARNINGS=8 LINT_INFOS=0`; `app/build/outputs/apk/debug/app-debug.apk` freshly built (`19289532` bytes); `javap -c -p` across all 223 `.class` files in `e2e/` yielded `ZERO_ANDROID_STUB_CALLS`.
- **Check 4 — Immutable Reference Integrity**: **PASS** — SHA-256 checksums for `esp32_pico_imu_telemetry.ino`, `python_telemetry_logger.py`, and `ANDROID_BLE_APP_SPEC.md` match baseline hashes byte-for-byte.
- **Check 5 — Workspace Hygiene**: **PASS** — Zero non-`.md` files in `.agents/teamwork/android_*` or `.agents/teamwork/orchestrator_1/`; zero `AGENTS.md` or `GEMINI.md` files anywhere in `.agents/teamwork/`.

---

## 1. Observation

### 1.1 Production Code Inspection (10 Modified Files + Spec Contracts)
All inspected under `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/`:
1. `transfer/TelemetryTransferManager.kt`:
   - `pendingAckFlightId` / `pendingAckSampleCount` (`lines 104-105`) are cleared in `handleStatusPacket` on `DiscState.IDLE`, `DiscState.IN_FLIGHT`, `sampleCount == 0L`, or mismatched `flightId`/`sampleCount` (`lines 284-292`), while preserved across disconnects. `commitCompletedBuffer` clears `activeBuffer` and partial buffer (`lines 542-543`) then calls `sendAckForSavedFlight` (`lines 544, 547-567`), and `handleAutoSyncCheck` (`lines 384-387`) / `handleSyncNow` (`lines 418-421`) retry `ACK_FLIGHT` directly without re-downloading or duplicating local saves.
   - `publishUiState()` guards `elapsedMs` with `if (transferStartClockMs > 0L) (clockMs() - transferStartClockMs).coerceAtLeast(0L) else 0L` (`lines 687-691`).
2. `ble/GattOperationQueue.kt`:
   - `driveStartLoop` (`lines 327-338`) checks `op.callerCancelled && activeOp === op && !op.settled` under `stateLock` before invoking `op.initiate(op.token)` and advances the queue cleanly.
3. `ble/AndroidBleGattClient.kt`:
   - `closeSpecificGattSafely` (`lines 832-849`) gates `gatt.disconnect()` on `BlePermissionHelper.hasConnectPermission(appContext)` and always invokes `gatt.close()` within `try/catch (SecurityException)`.
4. `csv/AndroidCsvExporter.kt`:
   - `writeFlightCsvAtomically` (`lines 161-183`) calls `ensureDirectory(parentDir)` and `File.createTempFile("${safePrefix}_", ".tmp", parentDir)`.
   - `CsvFormatter.kt` preserves exact 15-column header `millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps` matching `python_telemetry_logger.py:76-81`.
5. `ui/MainViewModel.kt`:
   - `exportMutex = Mutex()` and `pendingExportCount` (`lines 92-93`) serialize `runCsvExport` (`lines 276-336`) and `runCsvExportById` (`lines 338-411`) FIFO, keeping `isExporting = true` until `pendingExportCount == 0`.
   - `loadingFlightId` (`line 91`) is tracked in `selectFlight`/`clearSelectedFlight`; `deleteFlight` (`lines 223-257`) cancels matching `loadFlightJob`, resets `loadingFlightId`, clears `selectedFlight`/`isSelectedFlightLoading`/`selectedFlightError` when deleting the selected/loading flight, and clears `exportError = null, isExportError = false` (`lines 243-244`).
6. `ui/navigation/AppNavigation.kt`:
   - `AppRoutes.flightDetail(id)` (`lines 45-49`) validates `id.isNotBlank()` and encodes via `URLEncoder.encode(id, "UTF-8").replace("+", "%20")`. Blank-id guards appear at `lines 101, 168, 183`.
   - Inside `composable(AppRoutes.FLIGHT_DETAIL)`, `BackHandler(onBack = navigateBackFromDetail)` (`line 239`) shares `navigateBackFromDetail` (`lines 227-238`) with `FlightDetailScreen(onBack = navigateBackFromDetail)` (`line 251`), calling `viewModel.clearSelectedFlight()`.
7. `ui/HomeFormatters.kt`:
   - `formatPayloadDecimalKb` (`lines 76-80`) uses `Double` arithmetic; `formatTransferProgressLine` (`line 129`) clamps non-finite/negative throughput to `0.0`; `formatPeakSpeed` (`lines 134-138`) requires `>= 0.0`; `formatPeakSpin` (`lines 140-144`) uses `abs(...)` and `Locale.US`.
8. `ui/charts/TelemetryCharts.kt`:
   - `zoomViewport` (`line 217`) uses `max(1e-3, viewport.totalSpanSec / 50.0)` and `canZoomIn` (`lines 827-832`) gates ZoomIn `IconButton`.
   - `visibleIndexRange` (`lines 267-301`) handles non-finite bounds and `!includeNeighborMargin && rawLo > rawHi`; `detectHandoverIntervalsWithFallback` and `detectStaticIntervals` scan `0 until n` (`lines 460, 479, 485`); `computeYAxisRange` (`lines 327-361`) and `mapValueToY` (`lines 635-649`) use half-scaling (`* 0.5`) to prevent overflow on extreme finite doubles; `decimateMinMax` (`lines 364-435`) checks disjoint `indexRange` and uses `Long` for `maxPassThrough`; `findNearestSampleIndex` (`lines 531-567`) returns `null` if all timestamps are non-finite; `TelemetryCanvas` clamps `maxTextY`/`maxTextX` (`lines 1323, 1354`) and normalizes `min(rawX1, rawX2)` / `max(rawX1, rawX2)` for intervals (`lines 1373-1374, 1390-1391`).
9. `ui/screens/HomeScreen.kt`:
   - `DeviceSelectorDialog` `onRescan` (`lines 263-269`) gates `onStartScan()` on `hasBlePermissions`, otherwise invoking `onRequestBlePermissions()`.
10. `ui/screens/FlightsScreen.kt`:
    - Separates `isExportingThisFlight` and `isAnyExportInFlight` (`lines 140-141, 187-188, 227, 230`).
11. Protocol & Manifest contracts (`BleUuids.kt`, `BinaryCodec.kt`, `ControlCommand.kt`, `AndroidManifest.xml`):
    - UUIDs `7c8a0000`–`7c8a0003-9f2b-4c1a-8e3d-1a2b3c4d5e6f`, target MTU `247`, `STATUS` 12B, `DATA` 6B + N*32B, `CONTROL` `0x01`–`0x05`, and permissions (`BLUETOOTH_SCAN` `neverForLocation`, `BLUETOOTH_CONNECT`, legacy `BLUETOOTH`/`BLUETOOTH_ADMIN`/`ACCESS_FINE_LOCATION`/`ACCESS_COARSE_LOCATION` maxSdk 30) all match `ANDROID_BLE_APP_SPEC.md`.

### 1.2 Test Suite Integrity & Anti-Tautology
- `grep_search` across `app/src/test` for `@Ignore`, `Assume`, and `getDeclaredField|getDeclaredMethod|setAccessible`: **0 matches**.
- `E2eTier5Part1AdversarialTest.kt` (`t5_01`–`t5_11`): Exercises real `TelemetryTransferManager`, `MainViewModel`, `BinaryCodec`, `CsvFormatter`, `FileFlightRepository`, `GattOperationQueue`, and `AppRoutes` with independent wire-level `SimulatedEsp32Transport` (encodes/decodes raw little-endian bytes independently of `BinaryCodec`). `t5_05` (`lines 226-236`) reads real `AppNavigation.kt` via `AppManifestInspector.readProjectFile` and asserts `BackHandler(` / `BackHandler {`, plus validates `AppRoutes.flightDetail("flight 1")` and blank-id `IllegalArgumentException`.
- `E2eTier5Part2AdversarialTest.kt` (`t5_p2_01`–`t5_p2_11` + 9 `bug_*` tests): Exercises `TelemetryChartMath`, `HomeFormatters`, `FlightDetailFormatter`, `BlePermissionHelper`, `AndroidManifest.xml`/`file_paths.xml`, and `MainViewModel` async cancellation/mutex/error-clearing paths with concrete non-vacuous assertions.
- `E2eTier3PairwiseTest.kt` (`t3_14`, `lines 631-665`) and `E2eTier4WorkloadsTest.kt` (`t4_04`, `lines 287-339`): Verify post-failure `TRANSFER_READY` retries `ACK_FLIGHT` without re-downloading (`startTransferIndices() == listOf(0L)` / `listOf(0L, 105L)`) and without duplicating saved flights (`repo.flights.value.size == 1`).

### 1.3 Verbatim Build, Test, Lint, APK, and Bytecode Audit Outputs
```text
> Task :app:assembleDebug
> Task :app:testDebugUnitTest
> Task :app:lintReportDebug
> Task :app:lintDebug

BUILD SUCCESSFUL in 2m 38s
53 actionable tasks: 53 executed
GRADLE_EXIT=0
=== JAVAP BYTECODE AUDIT ===
ZERO_ANDROID_STUB_CALLS
=== APK CHECK ===
-rw-r--r-- 1 ayman ayman 19289532 Nov 23 11:02 app/build/outputs/apk/debug/app-debug.apk
```
Class count verified in `app/build/tmp/kotlin-classes/debugUnitTest/com/smartfrisbee/telemetry/e2e/*.class`: `223` `.class` files (non-empty glob).

Per-suite JUnit XML summary:
```text
app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.ble.BlePermissionHelperTest.xml: <testsuite name="com.smartfrisbee.telemetry.ble.BlePermissionHelperTest" tests="2" skipped="0" failures="0" errors="0" timestamp="2026-11-23T11:02:46.330Z" hostname="ayman-arch-thinkpad" time="0.051">
app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.ble.GattOperationQueueTest.xml: <testsuite name="com.smartfrisbee.telemetry.ble.GattOperationQueueTest" tests="8" skipped="0" failures="0" errors="0" timestamp="2026-11-23T11:02:46.386Z" hostname="ayman-arch-thinkpad" time="0.503">
app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.csv.CsvFormatterTest.xml: <testsuite name="com.smartfrisbee.telemetry.csv.CsvFormatterTest" tests="7" skipped="0" failures="0" errors="0" timestamp="2026-11-23T11:02:46.894Z" hostname="ayman-arch-thinkpad" time="0.044">
app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.e2e.E2eTier1FeatureTest.xml: <testsuite name="com.smartfrisbee.telemetry.e2e.E2eTier1FeatureTest" tests="100" skipped="0" failures="0" errors="0" timestamp="2026-11-23T11:02:46.959Z" hostname="ayman-arch-thinkpad" time="1.252">
app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.e2e.E2eTier2BoundaryTest.xml: <testsuite name="com.smartfrisbee.telemetry.e2e.E2eTier2BoundaryTest" tests="100" skipped="0" failures="0" errors="0" timestamp="2026-11-23T11:02:48.226Z" hostname="ayman-arch-thinkpad" time="0.581">
app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.e2e.E2eTier3PairwiseTest.xml: <testsuite name="com.smartfrisbee.telemetry.e2e.E2eTier3PairwiseTest" tests="24" skipped="0" failures="0" errors="0" timestamp="2026-11-23T11:02:48.810Z" hostname="ayman-arch-thinkpad" time="0.238">
app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.e2e.E2eTier4WorkloadsTest.xml: <testsuite name="com.smartfrisbee.telemetry.e2e.E2eTier4WorkloadsTest" tests="12" skipped="0" failures="0" errors="0" timestamp="2026-11-23T11:02:49.053Z" hostname="ayman-arch-thinkpad" time="0.777">
app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.e2e.E2eTier5Part1AdversarialTest.xml: <testsuite name="com.smartfrisbee.telemetry.e2e.E2eTier5Part1AdversarialTest" tests="11" skipped="0" failures="0" errors="0" timestamp="2026-11-23T11:02:49.832Z" hostname="ayman-arch-thinkpad" time="0.143">
app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.e2e.E2eTier5Part2AdversarialTest.xml: <testsuite name="com.smartfrisbee.telemetry.e2e.E2eTier5Part2AdversarialTest" tests="20" skipped="0" failures="0" errors="0" timestamp="2026-11-23T11:02:49.979Z" hostname="ayman-arch-thinkpad" time="0.084">
app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.model.ModelContractsTest.xml: <testsuite name="com.smartfrisbee.telemetry.model.ModelContractsTest" tests="10" skipped="0" failures="0" errors="0" timestamp="2026-11-23T11:02:50.066Z" hostname="ayman-arch-thinkpad" time="0.03">
app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.protocol.BinaryCodecTest.xml: <testsuite name="com.smartfrisbee.telemetry.protocol.BinaryCodecTest" tests="10" skipped="0" failures="0" errors="0" timestamp="2026-11-23T11:02:50.099Z" hostname="ayman-arch-thinkpad" time="0.005">
app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.protocol.FlightSummaryCalculatorTest.xml: <testsuite name="com.smartfrisbee.telemetry.protocol.FlightSummaryCalculatorTest" tests="5" skipped="0" failures="0" errors="0" timestamp="2026-11-23T11:02:50.107Z" hostname="ayman-arch-thinkpad" time="0.004">
app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.storage.FileFlightRepositoryTest.xml: <testsuite name="com.smartfrisbee.telemetry.storage.FileFlightRepositoryTest" tests="9" skipped="0" failures="0" errors="0" timestamp="2026-11-23T11:02:50.114Z" hostname="ayman-arch-thinkpad" time="0.191">
app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.transfer.TelemetryTransferManagerTest.xml: <testsuite name="com.smartfrisbee.telemetry.transfer.TelemetryTransferManagerTest" tests="12" skipped="0" failures="0" errors="0" timestamp="2026-11-23T11:02:50.309Z" hostname="ayman-arch-thinkpad" time="0.088">
app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.ui.HomeFormattersTest.xml: <testsuite name="com.smartfrisbee.telemetry.ui.HomeFormattersTest" tests="8" skipped="0" failures="0" errors="0" timestamp="2026-11-23T11:02:50.400Z" hostname="ayman-arch-thinkpad" time="0.003">
app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.ui.MainViewModelTest.xml: <testsuite name="com.smartfrisbee.telemetry.ui.MainViewModelTest" tests="7" skipped="0" failures="0" errors="0" timestamp="2026-11-23T11:02:50.406Z" hostname="ayman-arch-thinkpad" time="0.069">
app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.ui.charts.TelemetryChartsMathTest.xml: <testsuite name="com.smartfrisbee.telemetry.ui.charts.TelemetryChartsMathTest" tests="12" skipped="0" failures="0" errors="0" timestamp="2026-11-23T11:02:50.483Z" hostname="ayman-arch-thinkpad" time="0.004">
TOTAL_SUITES=17 TOTAL_TESTS=357 ERRORS=0 FAILURES=0 SKIPPED=0
```

Lint summary (`app/build/reports/lint-results-debug.xml`):
```text
LINT_ERRORS=0 LINT_WARNINGS=8 LINT_INFOS=0
  [Warning] OldTargetApi: Not targeting the latest versions of Android; compatibility modes apply. Consider testing and updating this version. Consult the `android.os.Build.VERSION_CODES` javadoc for details.
  [Warning] AndroidGradlePluginVersion: A newer version of Gradle than 8.14.3 is available: 8.14.8
  [Warning] GradleDependency: A newer version of androidx.core:core-ktx than 1.18.0 is available: 1.19.1
  [Warning] GradleDependency: A newer version of androidx.lifecycle:lifecycle-runtime-compose than 2.10.0 is available: 2.11.1
  [Warning] GradleDependency: A newer version of androidx.lifecycle:lifecycle-viewmodel-compose than 2.10.0 is available: 2.11.1
  [Warning] GradleDependency: A newer version of androidx.navigation:navigation-compose than 2.9.8 is available: 2.10.2
  [Warning] NewerVersionAvailable: A newer version of org.jetbrains.kotlinx:kotlinx-serialization-json than 1.11.0 is available: 1.13.0
  [Warning] MissingApplicationIcon: Should explicitly set `android:icon`, there is no default
```

### 1.4 Immutable Reference SHA-256 Verification
```text
c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada  /home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino
fccdc9552fd2b09b512110cc7bd74e4be364e611951ea4da636644bcb5def57d  /home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/python_telemetry_logger.py
0f35a3c31a7bfd06e2b12befa5d68e16983fa467b787e623a511f589af1dd3f6  /home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/ANDROID_BLE_APP_SPEC.md
```
All three match baseline checksums identically.

### 1.5 Workspace Hygiene & Pre-Populated Artifact Check
- `find ".../.agents/teamwork" \( -path "*/android_*/*" -o -path "*/orchestrator_1/*" \) ! -name "*.md" -print`: empty (0 violations).
- `find ".../.agents/teamwork" \( -name "AGENTS.md" -o -name "GEMINI.md" \) -print`: empty (0 violations).
- `find ".../test_app_ver1" -not -path "*/build/*" -not -path "*/.gradle/*" \( -name '*.log' -o -name '*result*' -o -name '*output*' \)`: only Kotlin compiler internal `.kotlin/errors/errors-*.log` files; zero fabricated test result/output artifacts.

---

## 2. Logic Chain
1. Direct reading of `ORIGINAL_REQUEST.md` establishes `Integrity mode: development`, `esp32_pico_imu_telemetry.ino` immutability, and strict compliance with `ANDROID_BLE_APP_SPEC.md` and `python_telemetry_logger.py`.
2. Phase 1 source inspection across all 10 modified production files and protocol/manifest contracts shows authentic logic for every M5 Phase 2 fix without hardcoded fixtures, facades, or protocol/UUID/CSV tampering.
3. Inspection of `E2eTier5Part1AdversarialTest.kt`, `E2eTier5Part2AdversarialTest.kt`, `E2eTier3PairwiseTest.kt`, `E2eTier4WorkloadsTest.kt`, and `E2eTestHarness.kt` plus `javap` bytecode verification confirms all 357 unit/E2E tests execute genuine production code on pure JVM with `ZERO_ANDROID_STUB_CALLS`, zero `@Ignore`/`Assume`/reflection cheats, and non-tautological assertions.
4. Independent `--rerun-tasks` Gradle execution confirms `assembleDebug`, `testDebugUnitTest` (`357/357` pass, `0` skipped/failed/errored), and `lintDebug` (`0` errors) succeed cleanly, while SHA-256 and workspace hygiene checks confirm zero tampering.
5. Applying Phase 2 flagging rules for `development` mode yields zero violations.

---

## 3. Caveats
- Compose UI runtime layout/drawing (`TelemetryCanvas`, `HomeScreen`, `FlightsScreen`, `AppNavigation` `BackHandler`), `AndroidBleGattClient.closeSpecificGattSafely`, and `AndroidCsvExporter.writeFlightCsvAtomically` require an Android runtime / physical BLE hardware for live execution and were audited here via compilation, `lintDebug`, source/XML inspection (`t5_05`, `t5_p2_10`), and pure-JVM state/logic verification.

---

## 4. Conclusion
**Verdict: CLEAN.** Milestone M5 Phase 2 of `test_app_ver1` passes all five forensic integrity checks with `357/357` passing unit and E2E tests, `0` lint errors, `ZERO_ANDROID_STUB_CALLS` across `223` `e2e/*.class` files, freshly built `app-debug.apk`, exact immutable reference SHA-256 matches, and clean workspace hygiene.

---

## 5. Verification Method
```bash
export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest lintDebug --rerun-tasks --no-daemon --console=plain
"$HOME/Android/jdks/jdk-21/bin/javap" -c -p app/build/tmp/kotlin-classes/debugUnitTest/com/smartfrisbee/telemetry/e2e/*.class | grep -E "android/" | grep -vE "androidx/lifecycle/" || echo "ZERO_ANDROID_STUB_CALLS"
sha256sum \
  "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino" \
  "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/python_telemetry_logger.py" \
  "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/ANDROID_BLE_APP_SPEC.md"
```
**Invalidation conditions**: Any failure/error/skip in the 17 JUnit suites (`357` tests), any `lintDebug` error, any `android/` bytecode reference outside `androidx/lifecycle/` in `e2e/*.class`, any SHA-256 mismatch on the three immutable reference files, or any non-`.md`/`AGENTS.md`/`GEMINI.md` file inside `.agents/teamwork/android_*` or `orchestrator_1/`.
