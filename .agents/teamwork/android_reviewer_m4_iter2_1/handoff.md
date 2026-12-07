# Handoff Report — `android_reviewer_m4_iter2_1` (M4 Iteration 2 Review)

**Handoff Type:** Hard (Independent review & verification complete)

---

## Review Summary

**Verdict**: **APPROVE**

All M4 Iteration 2 changes in `HomeFormatters.kt`, `MainViewModel.kt`, `AppNavigation.kt`, `HomeFormattersTest.kt`, and `MainViewModelTest.kt` are verified correct, integrity-clean, and compliant with `ANDROID_BLE_APP_SPEC.md`, `PROJECT.md`, and `ORIGINAL_REQUEST.md`. Dependent entry points (`MainActivity.kt`, `HomeScreen.kt`, `FlightsScreen.kt`, `ExportScreen.kt`, `FlightDetailScreen.kt`, `TelemetryTransferManager.kt`, `AndroidManifest.xml`, `BlePermissionHelper.kt`) remain spec-compliant.

---

## 1. Observation

1. **`HomeFormatters.formatStaticWaitDetail` (`HomeFormatters.kt:113-122` & `HomeFormattersTest.kt:98-120`)**:
   - Line 118: `val clampedMs = staticMs.coerceAtLeast(0)`
   - Line 119: `val safeFraction = (if (fraction.isFinite()) fraction else 0f).coerceIn(0f, 1f)`
   - Line 120: `val pct = (safeFraction * 100f).roundToInt()`
   - Line 121: `return "${formatSampleCount(clampedMs)} / ${formatSampleCount(thresholdMs)} ms ($pct%)"` (where `formatSampleCount(Int)` coerces `thresholdMs` via `.coerceAtLeast(0L)` at line 42).
   - `HomeFormattersTest.formatStaticWaitDetailGuardsNonFiniteAndOutOfRangeFractions` (`lines 99-120`) explicitly asserts `Float.NaN` -> `"2,400 / 4,000 ms (0%)"`, `Float.POSITIVE_INFINITY` -> `"2,400 / 4,000 ms (0%)"`, `Float.NEGATIVE_INFINITY` -> `"2,400 / 4,000 ms (0%)"`, `(-50, -0.25f)` -> `"0 / 4,000 ms (0%)"`, and `(4500, 1.5f)` -> `"4,500 / 4,000 ms (100%)"`.

2. **Feedback Isolation in `MainViewModel.kt` (`lines 44-45, 71-72, 111-112, 212-235, 267-268, 312-313, 387-394`) & `AppNavigation.kt` (`lines 93-101, 160-166, 173-205, 226`)**:
   - `AppUiState` and `LocalUiState` expose dedicated `flightActionMessage: String?` and `flightActionError: String?` fields separate from `exportStatusMessage`, `exportError`, `isExportError`, and `lastExportResult`.
   - `deleteFlight(id)` (`MainViewModel.kt:212-235`) sets only `flightActionMessage = "Deleted flight"` / `flightActionError = null` on success, and `flightActionMessage = null` / `flightActionError = "Failed to delete flight: ..."` on failure; it never mutates `exportStatusMessage`, `exportError`, `isExportError`, or `lastExportResult`.
   - `runCsvExport` (`lines 267-268`) and `runCsvExportById` (`lines 312-313`) clear `flightActionMessage = null` and `flightActionError = null` on export start.
   - `clearFlightActionFeedback()` (`lines 387-394`) clears both `flightActionMessage` and `flightActionError`.
   - `AppNavigation.kt` wires:
     - `FlightsScreen` (`lines 183-189`): `feedbackMessage = uiState.flightActionMessage ?: if (!uiState.isExportError) uiState.exportStatusMessage else null`, `errorMessage = uiState.flightActionError ?: uiState.exportError`, `onDismissFeedback` clears both.
     - `ExportScreen` (`lines 201-203`): receives only `lastExportResult = uiState.lastExportResult`, `exportError = uiState.exportError`, `onDismissFeedback = viewModel::clearExportStatusMessage` (delete errors cannot bleed into `ExportScreen`).
     - `FlightDetailScreen` (`lines 226, 246`): receives only `exportMessage = uiState.exportStatusMessage`, `onDismissExportMessage = viewModel::clearExportStatusMessage` (delete success/error cannot bleed into `FlightDetailScreen` Snackbar).
   - `MainViewModelTest.selectFlightLoadsFlightAndDeleteFlightClearsSelectedAndNewlySaved` (`lines 369-397`) verifies `flightActionMessage`, `flightActionError`, `clearFlightActionFeedback()`, and that `exportStatusMessage` and `exportError` remain `null` on both successful and failing deletes.

3. **Transient Feedback Clearing & Frame-1 / Stale-Flight Guards (`AppNavigation.kt:93-101, 160-166, 173-179, 207-248`)**:
   - All three navigation paths into `AppRoutes.flightDetail(...)` (`LaunchedEffect(uiState.newlySavedFlight?.id)` at `lines 95-97`, `HomeScreen` `onViewLastSavedFlight` at `lines 161-162`, and `FlightsScreen` `onFlightClick` at `lines 174-175`) invoke `viewModel.clearFlightActionFeedback()` and `viewModel.clearExportStatusMessage()` before navigating.
   - Grep across `app/src` for `selectFlight` confirms zero caller-side `viewModel.selectFlight(...)` calls; `selectFlight(flightId)` is called solely inside `AppRoutes.FLIGHT_DETAIL` (`LaunchedEffect(flightId)` at `line 218` and `onRetry` at `line 243`).
   - `AppRoutes.FLIGHT_DETAIL` (`lines 211-224`) computes:
     - `val matchingFlight = uiState.selectedFlight?.takeIf { it.meta.id == flightId }`
     - `val awaitingInitialLoad = flightId.isNotBlank() && matchingFlight == null && uiState.selectedFlightError == null`
     - Passes `flight = matchingFlight`, `isLoading = uiState.isSelectedFlightLoading || awaitingInitialLoad`, `errorMessage = uiState.selectedFlightError`.

4. **Spec Compliance of `MainActivity.kt`, `HomeScreen.kt`, `androidFactory`, `onCleared`, `pauseTransfer`, and BLE Permissions**:
   - `MainActivity.kt:15-41`: Uses `MainViewModel.androidFactory(applicationContext)`, `enableEdgeToEdge()`, `syncPermissionState()` in `onCreate` and `onResume`, and hosts `SmartFrisbeeApp(viewModel = viewModel)`.
   - `MainViewModel.kt:429-448, 399-402`: `androidFactory` captures `context.applicationContext` (no Activity leak), creates `AndroidBleGattClient`, `FileFlightRepository`, `AndroidCsvExporter`, and passes `onRelease = { bleClient.release() }`; `onCleared()` calls `super.onCleared(); onRelease()`. Verified by `MainViewModelTest.onClearedInvokesOnReleaseViaViewModelStore` (`lines 478-494`).
   - `MainViewModel.kt:152-157`: `pauseTransfer()` calls `transferManager.setAutoSync(false)` BEFORE `transferManager.pauseTransfer()`; `TelemetryTransferManager` processes events sequentially through a single coroutine on `Channel.UNLIMITED` (`TelemetryTransferManager.kt:121, 131-134`). Verified by `MainViewModelTest.pauseTransferDisablesAutoSyncSoTransferReadyDoesNotImmediatelyRestart` (`lines 440-475`).
   - `HomeScreen.kt:134-981`: Implements BLE status pill (`Disconnected`/`Scanning`/`Connecting`/`Connected` + RSSI), runtime BLE permission banner + `rememberBlePermissionRequester`, device/MTU/Mag/Cal/PSRAM banner, `Auto-Reconnect` toggle, `DiscStateBadge` (`IDLE`, pulsing `IN_FLIGHT`, `STATIC_WAIT` progress, `TRANSFER_READY` 100% Static, `TRANSFERRING` progress + elapsed + KB/s), `[ Sync Flight Now ]`, `Pause`, `(Auto-Sync)`, and static-only `Calibrate IMU` / `Zero Yaw / Vel` controls.
   - `AndroidManifest.xml:5-35, 52-60` & `BlePermissionHelper.kt:10-71`: Declares `BLUETOOTH`, `BLUETOOTH_ADMIN`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` (`maxSdkVersion="30"`), `BLUETOOTH_SCAN` (`usesPermissionFlags="neverForLocation"`), `BLUETOOTH_CONNECT`, `hardware.bluetooth_le` (`required="true"`), and `FileProvider`; `BlePermissionHelper` requests `BLUETOOTH_SCAN` + `BLUETOOTH_CONNECT` on API 31+ and `ACCESS_FINE_LOCATION` on API <= 30.

5. **Build, Unit Tests, Lint & Firmware Checksum**:
   - `flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest lintDebug --no-daemon --console=plain`: exited `0` (`BUILD SUCCESSFUL in 50s`).
   - `flock /tmp/test_app_ver1_gradle.lock ./gradlew testDebugUnitTest --rerun-tasks --no-daemon --console=plain`: exited `0` (`BUILD SUCCESSFUL in 42s`, `24 actionable tasks: 24 executed`).
   - Test XML totals across all 11 suites: `TOTAL: tests=90, failures=0, errors=0, skipped=0` (`HomeFormattersTest`: 8/8, `MainViewModelTest`: 7/7, `TelemetryChartsMathTest`: 12/12).
   - `app/build/reports/lint-results-debug.txt`: `0 errors, 8 warnings` (pre-existing dependency/targetSdk/missing-icon warnings only).
   - `sha256sum .../esp32_pico_imu_telemetry.ino`: `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada` (matches expected).

---

## 2. Logic Chain

1. **Non-finite & out-of-range formatting safety**: In Kotlin, `Float.NaN.coerceIn(0f, 1f)` evaluates to `NaN`, and `NaN.roundToInt()` throws `IllegalArgumentException`. Placing `if (fraction.isFinite()) fraction else 0f` *before* `.coerceIn(0f, 1f)` in `HomeFormatters.formatStaticWaitDetail` eliminates the crash path for `NaN`, `+Infinity`, and `-Infinity`, while `.coerceIn(0f, 1f)` clamps negative and `> 1f` inputs, and `coerceAtLeast(0)` protects `staticMs` and `thresholdMs` (Observation 1).
2. **UI feedback isolation**: Moving delete success/error out of `exportStatusMessage`/`exportError` into `flightActionMessage`/`flightActionError` and wiring only `exportStatusMessage` to `FlightDetailScreen` and `exportError`/`lastExportResult` to `ExportScreen` structurally prevents delete feedback from triggering `FlightDetailScreen` Snackbars or `ExportScreen` error banners, while clearing both feedback channels at all three `flightDetail` navigation call sites prevents stale feedback bleed across screen transitions (Observations 2 & 3).
3. **Frame-1 detail loading & stale-flight safety**: Removing caller-side `selectFlight()` calls avoids duplicate/racy `loadFlight` jobs, while `matchingFlight` (`uiState.selectedFlight?.takeIf { it.meta.id == flightId }`) suppresses any previously loaded flight and `awaitingInitialLoad` keeps `isLoading = true` on Frame 1 before `LaunchedEffect(flightId)` dispatches `selectFlight(flightId)` (Observation 3).
4. **Spec, lifecycle, and integrity verification**: `MainActivity`, `HomeScreen`, `androidFactory`, `onCleared`, `pauseTransfer` (disabling `autoSync` before `PauseTransfer`), and BLE permissions match the spec and contracts; a clean `--rerun-tasks` test execution confirms all 90 unit tests pass with real binary/file/transfer implementations (no shortcuts or hardcoded outputs), `lintDebug` reports 0 errors, and the ESP32 `.ino` checksum is unchanged (Observations 4 & 5).

---

## 3. Caveats (and Adversarial Minor Notes)

**Overall Risk Assessment**: **LOW**

1. **Headless JVM scope**: Instrumented Android UI tests (`@Composable` `NavHost` runtime transitions and `AndroidBleGattClient` against physical ESP32 hardware) were not executed on this headless JVM environment; `AppNavigation.kt`, `MainActivity.kt`, and UI screen wiring were verified via static inspection and `lintDebug` / `assembleDebug` compilation.
2. **[Low / Minor] System Back after a load error in `FLIGHT_DETAIL`**: If `selectFlight(flightA)` fails (`uiState.selectedFlightError != null`) and the user exits via the Android **system Back button** (bypassing the TopAppBar `onBack` button at `AppNavigation.kt:227-228` which calls `viewModel.clearSelectedFlight()`), `uiState.selectedFlightError` remains non-null; opening `flightB` will see `awaitingInitialLoad == false` for Frame 1 until `LaunchedEffect(flightId)` runs `viewModel.selectFlight(flightB)` and clears `selectedFlightError` on Frame 2. Non-blocking; if desired later, a `DisposableEffect(Unit) { onDispose { viewModel.clearSelectedFlight() } }` or tracking `selectedFlightErrorId` would close this 1-frame window.
3. **[Low / Minor] Undismissed `exportError` shadowing `flightActionMessage` on `FlightsScreen`**: In `AppNavigation.kt:183-185`, `FlightsScreen` passes `errorMessage = uiState.flightActionError ?: uiState.exportError`. If a CSV export fails on `FlightsScreen` (`exportError != null`) and the user deletes a flight without dismissing the export error banner first, `deleteFlight()` (which intentionally does not mutate `exportError`) leaves `exportError` non-null, so `FlightsScreen` (`lines 65-66`) continues showing the old export error instead of `"Deleted flight"`. Non-blocking UX nuance.

---

## 4. Conclusion

**APPROVE.** All M4 Iteration 2 review criteria for `HomeFormatters.kt`, `MainViewModel.kt`, `AppNavigation.kt`, `HomeFormattersTest.kt`, and `MainViewModelTest.kt` (plus dependent screens, lifecycle wiring, and BLE permissions) are satisfied with `assembleDebug` passing, `90/90` unit tests passing on a fresh `--rerun-tasks` run, `0` lint errors, no integrity violations, and `esp32_pico_imu_telemetry.ino` untouched.

---

## 5. Verification Method

Run the serialized Gradle build, fresh unit tests, lint, and firmware checksum verification:

```bash
export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest lintDebug --no-daemon --console=plain
flock /tmp/test_app_ver1_gradle.lock ./gradlew testDebugUnitTest --rerun-tasks --no-daemon --console=plain
sha256sum "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"
```

- **Files inspected**:
  - `app/src/main/java/com/smartfrisbee/telemetry/ui/HomeFormatters.kt` (`lines 113–122`)
  - `app/src/main/java/com/smartfrisbee/telemetry/ui/MainViewModel.kt`
  - `app/src/main/java/com/smartfrisbee/telemetry/ui/navigation/AppNavigation.kt`
  - `app/src/test/java/com/smartfrisbee/telemetry/ui/HomeFormattersTest.kt` (`lines 98–120`)
  - `app/src/test/java/com/smartfrisbee/telemetry/ui/MainViewModelTest.kt` (`lines 344–495`)
  - `app/src/main/java/com/smartfrisbee/telemetry/MainActivity.kt`
  - `app/src/main/java/com/smartfrisbee/telemetry/ui/screens/HomeScreen.kt`, `FlightsScreen.kt`, `ExportScreen.kt`, `FlightDetailScreen.kt`
  - `app/src/main/java/com/smartfrisbee/telemetry/transfer/TelemetryTransferManager.kt`
  - `app/src/main/AndroidManifest.xml`, `app/src/main/java/com/smartfrisbee/telemetry/ble/BlePermissionHelper.kt`, `AndroidBleGattClient.kt`
  - `app/build/reports/lint-results-debug.txt`, `app/build/test-results/testDebugUnitTest/TEST-*.xml`
- **Invalidation conditions**: Non-zero Gradle exit code, any test count `< 90` or any test failure/error/skip, any lint error, or `.ino` SHA-256 != `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`.
