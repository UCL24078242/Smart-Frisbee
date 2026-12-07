# Handoff Report — `android_reviewer_m4_1` (Milestone M4 Part 1 Review)

**Handoff Type:** Hard (Independent code, specification, and adversarial review complete)

## Review Summary

**Verdict**: **APPROVE**

**Overall Risk Assessment (Adversarial Challenge)**: **LOW**

---

## 1. Observation

### 1.1 Files Inspected
All target files in `Android App/test_app_ver1/app/src/`:
- `main/AndroidManifest.xml` (lines 1–64)
- `main/java/com/smartfrisbee/telemetry/MainActivity.kt` (lines 1–43)
- `main/java/com/smartfrisbee/telemetry/ui/theme/Theme.kt` (lines 1–251)
- `main/java/com/smartfrisbee/telemetry/ui/HomeFormatters.kt` (lines 1–170)
- `main/java/com/smartfrisbee/telemetry/ui/MainViewModel.kt` (lines 1–434)
- `main/java/com/smartfrisbee/telemetry/ui/screens/HomeScreen.kt` (lines 1–981)
- `main/java/com/smartfrisbee/telemetry/ui/navigation/AppNavigation.kt` (lines 1–241)
- `test/java/com/smartfrisbee/telemetry/ui/HomeFormattersTest.kt` (lines 1–170)
- `test/java/com/smartfrisbee/telemetry/ui/MainViewModelTest.kt` (lines 1–474)
- Cross-checked supporting dependencies: `TelemetryTransferManager.kt`, `BlePermissionHelper.kt`, `AndroidBleGattClient.kt`, `FileFlightRepository.kt`, `AndroidCsvExporter.kt`, `TelemetryModels.kt`, `strings.xml`, `file_paths.xml`, `app/build.gradle.kts`.

### 1.2 Specification & Code Observations
1. **Screen 1 Spec Compliance (`HomeScreen.kt`, `HomeFormatters.kt`, `Theme.kt`)**:
   - **BLE status pill** (`HomeScreen.kt:179-192, 271-322`; `HomeFormatters.kt:104-111`): Displays `BLE: Disconnected`, `BLE: Scanning`, `BLE: Connecting`, or `BLE: Connected (-58)` / `BLE: Connected` (when RSSI is null), with color-coded dot/icon and click handler to request permissions or open scanning/device selector when not connected.
   - **Device / RSSI / MTU / Mag / Cal banner + `PSRAM Full` chip** (`HomeScreen.kt:440-481`; `HomeFormatters.kt:81-102`): Formats `"Device: SmartFrisbee-ESP32  (RSSI -58)"`, `"MTU: 247 bytes | Mag: OK | Cal: OK"` (or `FAIL` / `Needed` / `--`), and conditionally displays a warning `"PSRAM Full"` chip when `status?.flags?.psramFull == true`.
   - **Disc State badge & state-specific visuals** (`HomeFormatters.kt:148-168`; `Theme.kt:40-140`; `HomeScreen.kt:554-664, 773-819`):
     - `IDLE` -> Grey (`0xFFE5E7EB` / `0xFF6B7280` light, `0xFF334155` / `0xFF94A3B8` dark)
     - `IN_FLIGHT` -> Amber (`0xFFFEF3C7` / `0xFFD97706` light, `0xFF78350F` / `0xFFFBBF24` dark) + infinite alpha pulse (`0.35f`–`1.0f`, `700ms` reverse)
     - `STATIC_WAIT` -> Blue (`0xFFDBEAFE` / `0xFF2563EB` light, `0xFF1E3A8A` / `0xFF60A5FA` dark) + `LinearProgressIndicator(progress = { transferState.staticWaitProgressFraction })` + `Static settle: ...`
     - `TRANSFER_READY` -> Green (`0xFFDCFCE7` / `0xFF16A34A` light, `0xFF14532D` / `0xFF4ADE80` dark) + `LinearProgressIndicator(progress = { 1f })` + `"100% Static"`
     - `TRANSFERRING` -> Teal (`0xFFCCFBF1` / `0xFF0D9488` light, `0xFF134E4A` / `0xFF2DD4BF` dark) + `LinearProgressIndicator` + `HomeFormatters.formatTransferProgressLine(progress)` (`received / total samples  •  elapsed s  •  KB/s`).
   - **Buffered flight metadata** (`HomeScreen.kt:666-698`; `HomeFormatters.kt:38-79`): Renders `"Buffered Flight: #04"`, `"Samples: 1,240  (12.4 s @ 100 Hz)"`, and `"Payload: 39.7 KB"` (`1240 * 32 / 1000.0 = 39.68 -> 39.7 KB`, formatted under `Locale.US`), plus partial buffer resume indicator when `partialBufferedCount > 0`.
   - **Sync & connection controls** (`HomeScreen.kt:490-538, 709-748, 843-876`):
     - `[ Sync Flight Now ]` `enabled = transferState.isManualSyncAllowed`
     - `Auto-Sync: ON/OFF` switch wired to `transferState.autoSyncEnabled` / `onSetAutoSync`
     - `Auto-Reconnect` switch wired to `transferState.autoReconnectEnabled` / `onSetAutoReconnect`
     - `[ Calibrate IMU ]` and `[ Zero Yaw / Vel ]` `enabled = transferState.isStaticControlAllowed`
   - **Runtime BLE permissions & device selector** (`HomeScreen.kt:100-131, 196-198, 255-267, 882-980`): `rememberBlePermissionRequester` uses `BlePermissionHelper.requiredPermissions()` with `RequestMultiplePermissions` and `ON_RESUME` lifecycle sync; `DeviceSelectorDialog` lists `DiscoveredBleDevice` items keyed by `address`, supports Rescan/Stop Scan/Close, and connects on click.

2. **`MainViewModel`, `AppNavigation`, `MainActivity` Observations**:
   - `MainViewModel.androidFactory(context)` (`MainViewModel.kt:412-431`) constructs real `AndroidBleGattClient(appContext)`, `FileFlightRepository(File(appContext.filesDir, "flights"))`, and `AndroidCsvExporter(appContext)`, passing `onRelease = { bleClient.release() }`.
   - `MainViewModel.onCleared()` (`MainViewModel.kt:382-385`) invokes `onRelease()`, which calls `AndroidBleGattClient.release()` (`disconnect()`, `dataOutbox.close()`, `scope.cancel()`).
   - `MainViewModel.pauseTransfer()` (`MainViewModel.kt:146-151`) invokes `transferManager.setAutoSync(false)` before `transferManager.pauseTransfer()`, queued sequentially on `TelemetryTransferManager`'s FIFO `Channel<Event>`.
   - Auto-navigation (`MainViewModel.kt:122-132, 364-366`; `AppNavigation.kt:93-100`): `MainViewModel` sets `newlySavedFlight` only when `saved.id != lastHandledSavedFlightId`; `AppNavigation` calls `viewModel.consumeNewlySavedFlight()` before `navController.navigate(AppRoutes.flightDetail(saved.id))`.
   - `MainActivity.kt` (`lines 15-42`) uses `MainViewModel.androidFactory(applicationContext)`, syncs permission state in `onCreate()` and `onResume()`, and hosts `SmartFrisbeeTheme { SmartFrisbeeApp(viewModel = viewModel) }`.

3. **`AndroidManifest.xml` Observations**:
   - Declares `BLUETOOTH`, `BLUETOOTH_ADMIN`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` with `android:maxSdkVersion="30"` (`lines 6-19`).
   - Declares `BLUETOOTH_SCAN` with `android:usesPermissionFlags="neverForLocation"` and `tools:targetApi="s"` (`lines 22-25`), and `BLUETOOTH_CONNECT` (`line 26`).
   - Declares `<uses-feature android:name="android.hardware.bluetooth_le" android:required="true" />` and `<uses-feature android:name="android.hardware.location" android:required="false" />` (`lines 29-34`).
   - Declares `androidx.core.content.FileProvider` (`lines 52-60`) referencing `@xml/file_paths` (`cache-path` `exports/` matching `AndroidCsvExporter`).

4. **Build, Unit Test, Lint & Firmware Checksum Observations**:
   - Serialized `./gradlew assembleDebug testDebugUnitTest lintDebug --no-daemon --console=plain` exited `0` (`BUILD SUCCESSFUL`).
   - Serialized `./gradlew testDebugUnitTest --rerun-tasks --no-daemon --console=plain` exited `0` (`BUILD SUCCESSFUL in 43s`, `24 actionable tasks: 24 executed`):
     - `HomeFormattersTest`: `7` tests, `0` failures, `0` skipped
     - `MainViewModelTest`: `7` tests, `0` failures, `0` skipped
     - Total across all 11 test suites: `87` tests, `0` failures, `0` skipped
   - `app/build/reports/lint-results-debug.txt`: `0 errors, 8 warnings` (all 8 warnings are `OldTargetApi`, `AndroidGradlePluginVersion`, `GradleDependency`, `NewerVersionAvailable`, and pre-existing `MissingApplicationIcon` on `<application>`; 0 errors and 0 warnings in M4 Kotlin files).
   - `sha256sum .../esp32_pico_imu_telemetry.ino`: `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada` (exact match).

---

## 2. Logic Chain

1. **Spec Compliance Verification**:
   - Each Screen 1 element in `ANDROID_BLE_APP_SPEC.md` (pill, device/capability/PSRAM banner, 5 disc state badge colors + pulse/progress visuals, `#XX` / `1,240  (12.4 s @ 100 Hz)` / decimal `39.7 KB`, `[ Sync Flight Now ]`, `Auto-Sync`, `Auto-Reconnect`, `[ Calibrate IMU ]`, `[ Zero Yaw / Vel ]`, permissions, device selector) maps directly to verified implementations in `HomeScreen.kt`, `HomeFormatters.kt`, and `Theme.kt`.
2. **Lifecycle & Concurrency Verification**:
   - Because `MainViewModel.pauseTransfer()` enqueues `SetAutoSync(false)` ahead of `PauseTransfer` in `TelemetryTransferManager`'s unbounded FIFO `Channel`, a subsequent `STATUS(TRANSFER_READY)` from the ESP32 cannot race and auto-restart `START_TRANSFER` (verified by code inspection and `MainViewModelTest.pauseTransferDisablesAutoSyncSoTransferReadyDoesNotImmediatelyRestart`).
   - Because `lastHandledSavedFlightId` tracks the unique `SavedFlightMeta.id` and `AppNavigation` clears `newlySavedFlight` via `consumeNewlySavedFlight()` immediately upon handling `LaunchedEffect(uiState.newlySavedFlight?.id)`, navigating back or rotating the screen will not re-trigger auto-navigation.
   - `MainViewModel.onCleared()` guarantees `AndroidBleGattClient.release()` is called when the `ViewModelStore` clears.
3. **Integrity & Build Verification**:
   - No hardcoded test outputs, dummy facades, or bypassed implementations were found: `androidFactory` wires real production classes, `MainViewModelTest` exercises real `TelemetryTransferManager` + `FileFlightRepository` + `BinaryCodec` over `FakeBleTransport`, and all 87 tests executed cleanly on `--rerun-tasks` with 0 lint errors and an unmodified `.ino` file.

### Minor Non-Blocking Observations (No Changes Requested)
- **[Minor] Duplicate `selectFlight` trigger on navigation** (`AppNavigation.kt:96, 160, 172, 207`): `selectFlight(id)` is invoked by the navigation trigger and again inside `composable(AppRoutes.FLIGHT_DETAIL)`'s `LaunchedEffect(flightId)`. Safe because `MainViewModel.selectFlight` cancels any prior `loadFlightJob`, though the caller-side call is redundant.
- **[Minor] Overlapping export launches** (`MainViewModel.kt:250-349`): `runCsvExport` / `runCsvExportById` do not cancel/ignore overlapping invocations if called programmatically while `isExporting == true`, though UI screens gate export buttons on `!isExporting` and `FileFlightRepository` serializes via `Mutex`.

---

## 3. Caveats

- Physical Android device execution (live BLE scanning/GATT notifications with ESP32 hardware, runtime permission dialog UX across Android API 26–35, `MediaStore.Downloads` insertion, `ACTION_SEND` chooser, and Compose UI rendering) was not executed on an emulator or physical device; verification covers static/code/spec inspection, Android lint, debug APK assembly, and JVM unit tests (`testDebugUnitTest`).
- M4 Part 2 files (`TelemetryCharts.kt`, `FlightDetailScreen.kt`, `FlightsScreen.kt`, `ExportScreen.kt`, `TelemetryChartsMathTest.kt`) were only checked at their `AppNavigation` / `MainViewModel` call boundaries and are outside Part 1's primary review scope.

---

## 4. Conclusion

**Verdict: APPROVE.**
Milestone M4 Part 1 (`AndroidManifest.xml`, `MainActivity.kt`, `Theme.kt`, `MainViewModel.kt`, `HomeFormatters.kt`, `HomeScreen.kt`, `AppNavigation.kt`, `HomeFormattersTest.kt`, `MainViewModelTest.kt`) strictly satisfies `ANDROID_BLE_APP_SPEC.md`, `PROJECT.md`, and `ORIGINAL_REQUEST.md`, passes `assembleDebug`, `testDebugUnitTest` (87/87 tests, 14/14 in `HomeFormattersTest` + `MainViewModelTest`), and `lintDebug` (0 errors), and leaves `esp32_pico_imu_telemetry.ino` untouched.

---

## 5. Verification Method

Run the following commands to independently reproduce all verification checks:

```bash
export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest lintDebug --no-daemon --console=plain
flock /tmp/test_app_ver1_gradle.lock ./gradlew testDebugUnitTest --rerun-tasks --no-daemon --console=plain
sha256sum "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"
```

Expected:
- Exit code `0` on both Gradle commands.
- `app/build/test-results/testDebugUnitTest/TEST-*.xml` shows 87 total tests, 0 failures, 0 skipped (`HomeFormattersTest`: 7, `MainViewModelTest`: 7).
- `app/build/reports/lint-results-debug.txt` reports `0 errors`.
- `.ino` SHA-256 equals `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`.

**Invalidation conditions**: Any failure in `assembleDebug`, `testDebugUnitTest`, or `lintDebug` error count > 0, or any change to `esp32_pico_imu_telemetry.ino`.
