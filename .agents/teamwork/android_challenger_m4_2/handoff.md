# Handoff Report — `android_challenger_m4_2` (Milestone M4 Empirical Verification)

**Handoff Type:** Hard (Verification complete)  
**Verdict:** **APPROVE**

---

## 1. Observation

1. **Serialized Debug APK Build & Unit Test Results**:
   - Executed `flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug --no-daemon --console=plain` in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`: exited `0` (`BUILD SUCCESSFUL in 10s`).
   - Executed `flock /tmp/test_app_ver1_gradle.lock ./gradlew testDebugUnitTest --no-daemon --console=plain`: exited `0` (`BUILD SUCCESSFUL in 11s`).
   - Inspected all 11 JUnit XML reports in `app/build/test-results/testDebugUnitTest/*.xml`: `87` tests total (`BlePermissionHelperTest`: 2, `GattOperationQueueTest`: 8, `CsvFormatterTest`: 7, `ModelContractsTest`: 10, `BinaryCodecTest`: 10, `FlightSummaryCalculatorTest`: 5, `FileFlightRepositoryTest`: 9, `TelemetryTransferManagerTest`: 12, `HomeFormattersTest`: 7, `MainViewModelTest`: 7, `TelemetryChartsMathTest`: 10), all `skipped="0" failures="0" errors="0"`.
   - Verified output APK exists at `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/build/outputs/apk/debug/app-debug.apk` (`19M`).

2. **Compiled APK Binary Manifest Inspection (`aapt2` & `apkanalyzer`)**:
   - `aapt2 dump badging`, `aapt2 dump xmltree --file AndroidManifest.xml`, and `apkanalyzer manifest print` on `app-debug.apk` directly show:
     - Package `com.smartfrisbee.telemetry`, `minSdkVersion='26'`, `targetSdkVersion='35'`, `compileSdkVersion='36'`.
     - `android.permission.BLUETOOTH_SCAN` with `usesPermissionFlags='neverForLocation'` (`0x00010000` in `xmltree` / `0x10000` in `apkanalyzer`).
     - `android.permission.BLUETOOTH_CONNECT`.
     - Legacy `android.permission.BLUETOOTH`, `android.permission.BLUETOOTH_ADMIN`, `android.permission.ACCESS_FINE_LOCATION`, and `android.permission.ACCESS_COARSE_LOCATION`, all with `maxSdkVersion='30'`.
     - `<uses-feature android:name="android.hardware.bluetooth_le" android:required="true" />` and `<uses-feature android:name="android.hardware.location" android:required="false" />`.
     - Launcher activity `com.smartfrisbee.telemetry.MainActivity` (`exported=true`, `android.intent.action.MAIN`, `android.intent.category.LAUNCHER`).
     - `androidx.core.content.FileProvider` (`authorities="com.smartfrisbee.telemetry.fileprovider"`, `exported=false`, `grantUriPermissions=true`, `meta-data android.support.FILE_PROVIDER_PATHS=@0x7f0b0000`).
   - `aapt2 dump xmltree --file res/xml/file_paths.xml app-debug.apk` confirms `exports_cache` (`path="exports/"`), `exports_files` (`path="exports/"`), and `exports_external_downloads` (`path="Download/"`), matching `AndroidCsvExporter.kt` (`cacheDir/exports`, `filesDir/exports`, and `getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)`).

3. **Compiled DEX Packaging & Wiring Verification (`unzip -l` & `dexdump`)**:
   - `unzip -l app-debug.apk` confirms `classes.dex` through `classes13.dex` are packaged.
   - `dexdump` across extracted `classes*.dex` confirms all app & M4 UI classes are compiled into the APK:
     - `Lcom/smartfrisbee/telemetry/MainActivity;` (in `classes6.dex`), whose disassembled bytecode (`dexdump -d`) invokes `MainViewModel$Companion.androidFactory`, `MainActivity.syncPermissionState`, `ThemeKt.SmartFrisbeeTheme`, and `AppNavigationKt.SmartFrisbeeApp`.
     - `Lcom/smartfrisbee/telemetry/ui/navigation/AppNavigationKt;`, `AppRoutes`, `BottomNavTab`.
     - `Lcom/smartfrisbee/telemetry/ui/MainViewModel;` and `AppUiState`.
     - `Lcom/smartfrisbee/telemetry/ui/screens/HomeScreenKt;`, `FlightsScreenKt;`, `FlightDetailScreenKt;`, `ExportScreenKt;`.
     - `Lcom/smartfrisbee/telemetry/ui/charts/TelemetryChartsKt;`, `TelemetryChartMath;`, `TelemetryPlotTab;`.
     - `Lcom/smartfrisbee/telemetry/ui/theme/ThemeKt;`, `HomeFormatters;`, plus M1–M3 classes (`ble/`, `transfer/`, `protocol/`, `csv/`, `storage/`, `model/`).

4. **Source Inspection of UI/Navigation Wiring & Stub/Dummy Audit**:
   - `MainActivity.kt` (`lines 15–41`) initializes `MainViewModel` via `MainViewModel.androidFactory(applicationContext)`, calls `syncPermissionState()` in `onCreate()` and `onResume()`, and renders `SmartFrisbeeTheme { SmartFrisbeeApp(viewModel = viewModel) }`.
   - `AppNavigation.kt` (`lines 38–239`) defines 4 routes in `AppRoutes` (`home`, `flights`, `export`, `flight/{id}`), 3 `BottomNavTab` items (`HOME`, `FLIGHTS`, `EXPORT`), and wires all 4 routes in `NavHost`:
     - `HOME` -> `HomeScreen` (BLE status pill, permission banner, device/MTU/Mag/Cal/PSRAM card, disc state badge/progress/countdown, Sync/Pause/Auto-Sync, static-only `Calibrate IMU` & `Zero Yaw / Vel`, `DeviceSelectorDialog`, and `onViewLastSavedFlight`).
     - `FLIGHTS` -> `FlightsScreen` (repository-backed list, open detail -> `flight/{id}`, CSV share, delete confirmation dialog).
     - `EXPORT` -> `ExportScreen` (flight selector, filename & 15-col schema preview via `CsvFormatter.CSV_HEADER`, `Save to Downloads`, `Share CSV`).
     - `FLIGHT_DETAIL` -> `FlightDetailScreen` (back to Flights, `Flight #XX (duration)`, `[CSV]` dropdown, summary metrics, 4 tabbed `TelemetryChartCard` Canvas plots).
     - `LaunchedEffect(uiState.newlySavedFlight?.id)` consumes `newlySavedFlight` and navigates to `flight/{id}`.
   - Regex grep `\b(TODO|FIXME|NotImplementedError|dummy|fake|stub|placeholder|hardcoded)\b` (case-insensitive) over `app/src/main` returned 0 matches.
   - `CsvFormatter.CSV_HEADER` (`"millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps"`) matches `python_telemetry_logger.py` (`lines 76–81`) verbatim.

5. **Protected / Reference File Integrity**:
   - `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino`: SHA-256 `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada` (matches baseline, mtime `2026-11-05 11:40:01 +0000`).
   - `Code/esp32_pico_imu_telemetry/python_telemetry_logger.py`: SHA-256 `fccdc9552fd2b09b512110cc7bd74e4be364e611951ea4da636644bcb5def57d` (mtime `2026-11-05 11:40:01 +0000`).
   - `Android App/ANDROID_BLE_APP_SPEC.md`: SHA-256 `0f35a3c31a7bfd06e2b12befa5d68e16983fa467b787e623a511f589af1dd3f6` (mtime `2026-11-23 08:04:41.356283763 +0000`).

---

## 2. Logic Chain

1. Observation 1 confirms `assembleDebug` succeeds cleanly on the current workspace and all 87 JVM unit tests pass with 0 failures/skips.
2. Observations 2 and 3 prove from the compiled binary APK artifacts (`AndroidManifest.xml`, `res/xml/file_paths.xml`, and `classes*.dex`), rather than source files alone, that all required Android 12+ and legacy BLE permissions, `neverForLocation`, `maxSdkVersion="30"`, `FileProvider`, `MainActivity` launcher registration, and all M4 UI/navigation/chart classes are actually packaged and wired into `app-debug.apk`.
3. Observation 4 confirms across `MainActivity.kt`, `AppNavigation.kt`, `MainViewModel.kt`, and all 4 screens that there are zero dead routes, zero TODO/stub placeholders, zero hardcoded dummy flights, and consistent `FileProvider` / 15-column CSV schema wiring.
4. Observation 5 confirms the ESP32 `.ino` firmware matches the exact required SHA-256 and both `python_telemetry_logger.py` and `ANDROID_BLE_APP_SPEC.md` remain untouched.

---

## 3. Caveats

- Verification was performed via static source audit, APK binary inspection (`aapt2`, `apkanalyzer`, `dexdump`), Gradle compilation, and JVM unit tests. No physical Android device or emulator was attached to execute live UI rendering, runtime BLE scanning/GATT transfers, `MediaStore.Downloads` insertion, or `ACTION_SEND` Share Sheet intents.

---

## 4. Conclusion

**APPROVE** Milestone M4. `app-debug.apk` compiles cleanly, embeds the required BLE permissions (`BLUETOOTH_SCAN` with `neverForLocation`, `BLUETOOTH_CONNECT`, legacy `maxSdkVersion="30"` permissions), `FileProvider`, `MainActivity`, and all 4 genuinely wired Compose screens (`HomeScreen`, `FlightsScreen`, `FlightDetailScreen`, `ExportScreen`) via `AppNavigation` with no dead routes, stubs, or dummy data, while `esp32_pico_imu_telemetry.ino`, `python_telemetry_logger.py`, and `ANDROID_BLE_APP_SPEC.md` remain untouched.

---

## 5. Verification Method

Run the following commands to independently reproduce every finding:

```bash
export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest --no-daemon --console=plain

APK="app/build/outputs/apk/debug/app-debug.apk"
"$ANDROID_HOME/build-tools/36.0.0/aapt2" dump badging "$APK"
"$ANDROID_HOME/build-tools/36.0.0/aapt2" dump xmltree --file AndroidManifest.xml "$APK"
"$ANDROID_HOME/build-tools/36.0.0/aapt2" dump xmltree --file res/xml/file_paths.xml "$APK"
"$ANDROID_HOME/cmdline-tools/latest/bin/apkanalyzer" manifest print "$APK"

TMPDEX=$(mktemp -d)
unzip -q "$APK" "classes*.dex" -d "$TMPDEX"
for f in "$TMPDEX"/classes*.dex; do
  "$ANDROID_HOME/build-tools/36.0.0/dexdump" "$f" | grep -E "Class descriptor.*Lcom/smartfrisbee/telemetry/" || true
done
rm -rf "$TMPDEX"

sha256sum \
  "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino" \
  "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/python_telemetry_logger.py" \
  "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/ANDROID_BLE_APP_SPEC.md"
```

**Invalidation conditions**: Non-zero exit from `assembleDebug` or `testDebugUnitTest`, missing manifest permissions/flags/FileProvider in `aapt2`/`apkanalyzer`, missing `MainActivity` or UI classes in `classes*.dex`, any TODO/stub/dummy data in `app/src/main`, or any checksum drift on the `.ino`, `.py`, or spec files.
