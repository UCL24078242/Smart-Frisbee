# Handoff Report — `android_worker_m4_1` (Milestone M4: Companion App UI, Charts & Navigation)

**Handoff Type:** Hard (Implementation & verification complete)

---

## 1. Observation

1. **Pre-read & Existing Codebase Verification**:
   - Verified `Android App/test_app_ver1/app/build.gradle.kts` (`compileSdk = 36`, `targetSdk = 35`, `minSdk = 26`, Compose BOM `2026.06.01`, `navigation-compose:2.9.8`, `kotlinx-coroutines-test:1.11.0`, `unitTests.isReturnDefaultValues = true`).
   - Verified M1–M3 contracts in `model/Contracts.kt`, `model/TelemetryModels.kt`, `csv/AndroidCsvExporter.kt`, `csv/CsvFormatter.kt`, `ble/BlePermissionHelper.kt`, `ble/AndroidBleGattClient.kt`, and `transfer/TelemetryTransferManager.kt`.
   - Observed `AndroidCsvExporter.shareCsv(flight)` (`csv/AndroidCsvExporter.kt:52-97`) builds the `Intent.ACTION_SEND` + `Intent.createChooser` intent and launches it directly via `shareLauncher` or `appContext.startActivity(chooserIntent)` with `FLAG_ACTIVITY_NEW_TASK`.
   - Observed `TelemetryTransferManager.handlePauseTransfer()` (`transfer/TelemetryTransferManager.kt:540-557`) does not modify `autoSyncEnabled`, while `handleStatusPacket()` triggers `START_TRANSFER` on `TRANSFER_READY` whenever `autoSyncEnabled == true`.
2. **Files Created / Modified (All within M4 Write Ownership)**:
   - `app/src/main/AndroidManifest.xml`: added `<uses-feature android:name="android.hardware.location" android:required="false" />` (`lines 32-34`), preserving all existing BLE permissions, `maxSdkVersion="30"`, `usesPermissionFlags="neverForLocation"`, and `FileProvider`.
   - `app/src/main/java/com/smartfrisbee/telemetry/ui/theme/Theme.kt`: `SmartFrisbeeTheme`, high-contrast Light/Dark `ColorScheme`, `TabularNumeralStyle`, and `LocalTelemetryColors` (`TelemetryColors` with `StatusBadgeColors` for `DISCONNECTED`, `IDLE`, `IN_FLIGHT`, `STATIC_WAIT`, `TRANSFER_READY`, `TRANSFERRING`, `UNKNOWN`).
   - `app/src/main/java/com/smartfrisbee/telemetry/ui/HomeFormatters.kt`: `HomeFormatters`, `DiscBadgeTone`, `DiscBadgeInfo` using `Locale.US` and `SampleRateHz == 0` defensive guards.
   - `app/src/main/java/com/smartfrisbee/telemetry/ui/charts/TelemetryCharts.kt`: pure-Kotlin `TelemetryChartMath` + `TelemetryPlotTab`, `SpinPlotUnit`, `ChartInteractionMode`, `ChartSeriesSpec`, `ChartPoint`, `HandoverInterval`, `TimeDomain`, `PlotViewport`, `YAxisRange` + Compose `TelemetryChartCard` and `TelemetryCanvas`.
   - `app/src/main/java/com/smartfrisbee/telemetry/ui/MainViewModel.kt`: `AppUiState`, `MainViewModel`, `MainViewModel.Factory`, `MainViewModel.androidFactory(context)`.
   - `app/src/main/java/com/smartfrisbee/telemetry/ui/screens/HomeScreen.kt`: `rememberBlePermissionRequester`, `HomeScreen`, `BleStatusPill`, `BlePermissionBanner`, `InlineFeedbackBanner`, `DeviceInfoAndConnectionCard`, `DiscStatusAndSyncCard`, `DiscStateBadge`, `StaticControlsCard`, `DeviceSelectorDialog`.
   - `app/src/main/java/com/smartfrisbee/telemetry/ui/screens/FlightsScreen.kt`: `FlightsScreen`, `FlightHistoryCard`, delete confirmation `AlertDialog`.
   - `app/src/main/java/com/smartfrisbee/telemetry/ui/screens/FlightDetailScreen.kt`: `FlightDetailFormatter` + `FlightDetailScreen`.
   - `app/src/main/java/com/smartfrisbee/telemetry/ui/screens/ExportScreen.kt`: `ExportScreen`, `ExportFeedbackBanner`.
   - `app/src/main/java/com/smartfrisbee/telemetry/ui/navigation/AppNavigation.kt`: `AppRoutes`, `BottomNavTab`, `SmartFrisbeeApp`.
   - `app/src/main/java/com/smartfrisbee/telemetry/MainActivity.kt`: hosts `SmartFrisbeeTheme { SmartFrisbeeApp(viewModel = viewModel) }` with `MainViewModel.androidFactory(applicationContext)` and permission sync in `onCreate()` / `onResume()`.
   - Unit tests:
     - `app/src/test/java/com/smartfrisbee/telemetry/ui/MainViewModelTest.kt` (7 tests)
     - `app/src/test/java/com/smartfrisbee/telemetry/ui/HomeFormattersTest.kt` (7 tests)
     - `app/src/test/java/com/smartfrisbee/telemetry/ui/charts/TelemetryChartsMathTest.kt` (10 tests)
3. **Final Build, Test & Checksum Results**:
   - `flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest lintDebug --no-daemon --console=plain` exited `0` (`BUILD SUCCESSFUL in 1m 8s`).
   - Debug APK produced at `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/build/outputs/apk/debug/app-debug.apk` (`19M`).
   - All `87` JVM unit tests passed (`0` failures, `0` skipped: 63 existing M1–M3 tests + 24 new M4 tests).
   - `lint-results-debug.txt`: `0 errors, 8 warnings` (all 8 warnings are pre-existing M1 Gradle/SDK version checks + `MissingApplicationIcon`; 0 warnings in M4 files).
   - `esp32_pico_imu_telemetry.ino` SHA-256: `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada` (exact match).

---

## 2. Logic Chain

1. **Cross-Blueprint Reconciliation**:
   - Placed `TelemetryCharts.kt` in `ui/charts/` and `AppNavigation.kt` in `ui/navigation/` per the dispatch Write Ownership paths, avoiding any package mismatch with `PROJECT.md` draft paths.
   - Unified `AppUiState` in `MainViewModel.kt` so `ExportScreen` receives `exportSelectedFlightId`, `lastExportResult`, and `exportError`, `FlightsScreen` receives `exportingFlightId` and feedback/error messages, and `FlightDetailScreen` receives `selectedFlight`, loading/error states, and `exportStatusMessage` without duplicating state in composables.
2. **Lifecycle & Transfer State Safety (`MainViewModel.kt`)**:
   - `androidFactory(context)` lazily constructs `AndroidBleGattClient`, `FileFlightRepository`, and `AndroidCsvExporter` inside `Factory.create(...)` and passes `onRelease = { bleClient.release() }` to `MainViewModel.onCleared()`.
   - `pauseTransfer()` calls `transferManager.setAutoSync(false)` before `transferManager.pauseTransfer()`, guaranteeing via `TelemetryTransferManager`'s serialized `Channel` that a subsequent `STATUS(TRANSFER_READY)` will not immediately re-trigger `START_TRANSFER`.
   - `AppNavigation.kt` consumes `newlySavedFlight` via `viewModel.consumeNewlySavedFlight()` inside `LaunchedEffect` before navigating to `flight/{id}`, preventing back-navigation loops.
3. **Spec Compliance Across Screens 1–2 & Tabs**:
   - **Screen 1 (`HomeScreen.kt`)**: Binds `[ Sync Flight Now ]` strictly to `transferState.isManualSyncAllowed` and `[ Calibrate IMU ]` / `[ Zero Yaw / Vel ]` strictly to `transferState.isStaticControlAllowed`; shows BLE status pill with RSSI, MTU/Mag/Cal banner, `PSRAM Full` chip, disc state badges (`IDLE` Grey, `IN_FLIGHT` Amber with pulse, `STATIC_WAIT` Blue + countdown bar, `TRANSFER_READY` Green + `100% Static`, `TRANSFERRING` Teal + progress/KB/s), buffered metadata (`#04`, `1,240  (12.4 s @ 100 Hz)`, `39.7 KB`), runtime BLE permission banner wired to `rememberBlePermissionRequester`, and `DeviceSelectorDialog`.
   - **Screen 2 (`FlightDetailScreen.kt` + `TelemetryCharts.kt`)**: Displays summary card (`Flight #XX`, duration & samples, Peak Speed `m/s` + `km/h`, Peak Spin `RPM` + `deg/s`, Max Roll/Pitch), `[CSV]` dropdown (`Share CSV` + `Save to Downloads`), and 4 tabbed custom `Canvas` plots (`Orientation`, `Speed` with `Show vx / vy / vz` toggle, `Spin` defaulting to `RPM` (`mag_spin_rpm` vs `gyro_spin_dps / 6.0`) with `RPM | deg/s` toggle, and `Accel`) with min-max decimation, pinch/button zoom, drag pan, tap/drag sample scrubbing, handover (`0x0002` / `0x0040` / heuristic) shading, and static/ZUPT (`0x0001` / heuristic) shading.
   - **Deterministic `MainViewModelTest` under `kotlinx-coroutines-test:1.11.0`**: Uses `MainDispatcherRule(StandardTestDispatcher())`, advances `stateIn` emissions via `advanceUntilIdle()`, and clears `ViewModelStore` in `finally` so `viewModelScope` collectors never leak or hang `runTest`.

---

## 3. Caveats

- Physical BLE scanning/GATT transfers, `MediaStore.Downloads` writing, `ACTION_CHOOSER` UI presentation, and touch/pinch chart ergonomics were verified via compilation, lint, and JVM unit tests (`testDebugUnitTest`), not on a physical Android device or emulator.
- M1–M3 files (`model/*`, `protocol/*`, `csv/*`, `storage/*`, `ble/*`, `transfer/*`) and `python_telemetry_logger.py` / `ANDROID_BLE_APP_SPEC.md` / `esp32_pico_imu_telemetry.ino` were not modified.

---

## 4. Conclusion

Milestone M4 (Companion App UI, Charts & Navigation) is completely implemented and verified in `Android App/test_app_ver1`: all 4 screens, custom interactive Canvas charts, `MainViewModel`, `SmartFrisbeeTheme`, `AppNavigation`, `MainActivity`, manifest feature polish, and 24 new M4 unit tests compile and pass with 0 lint errors and an unmodified `.ino` firmware file.

---

## 5. Verification Method

Run the serialized Gradle build, unit test suite, and lint check, plus firmware checksum verification:

```bash
export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest lintDebug --no-daemon --console=plain
```

Observed result:
- Exit code `0` (`BUILD SUCCESSFUL in 1m 8s`).
- Output APK: `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/build/outputs/apk/debug/app-debug.apk` (`19M`).
- Unit tests (`testDebugUnitTest`): `87 tests, 0 failures, 0 skipped` (`BlePermissionHelperTest`: 2, `GattOperationQueueTest`: 8, `CsvFormatterTest`: 7, `ModelContractsTest`: 10, `BinaryCodecTest`: 10, `FlightSummaryCalculatorTest`: 5, `FileFlightRepositoryTest`: 9, `TelemetryTransferManagerTest`: 12, `HomeFormattersTest`: 7, `MainViewModelTest`: 7, `TelemetryChartsMathTest`: 10).
- Lint (`lintDebug`): `0 errors, 8 warnings` (0 warnings in M4 files).

Firmware checksum verification:
```bash
sha256sum "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"
```
Observed output:
```text
c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada  /home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino
```

**Invalidation conditions**: Any failure in `assembleDebug`, `testDebugUnitTest`, or `lintDebug` error count > 0, or any mismatch against the baseline `.ino` SHA-256.
