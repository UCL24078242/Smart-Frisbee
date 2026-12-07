# Handoff Report — `android_challenger_m4_iter2_2` (M4 Iteration 2 APK, Manifest, DEX & Lint Challenge)

**Handoff Type:** Hard  
**Verdict:** **APPROVE**

---

## 1. Observation

1. **Gradle Build & Lint Execution**:
   - Command:
     ```bash
     export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
     cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
     flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug lintDebug --no-daemon --console=plain
     ```
   - Result: Exited with code `0` (`BUILD SUCCESSFUL in 12s`, `48 actionable tasks: 1 executed, 47 up-to-date`).
   - Output APK: `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/build/outputs/apk/debug/app-debug.apk` (`19,289,532` bytes).

2. **Compiled Manifest & Resource Verification (`aapt2` / `apkanalyzer`)**:
   - `apkanalyzer manifest print app-debug.apk` and `aapt2 dump badging app-debug.apk`:
     - `package="com.smartfrisbee.telemetry"`, `versionCode="1"`, `versionName="1.0"`, `minSdkVersion="26"`, `targetSdkVersion="35"`, `compileSdkVersion="36"`.
     - Legacy BLE & location permissions (`maxSdkVersion="30"`):
       - `android.permission.BLUETOOTH` (`maxSdkVersion="30"`)
       - `android.permission.BLUETOOTH_ADMIN` (`maxSdkVersion="30"`)
       - `android.permission.ACCESS_FINE_LOCATION` (`maxSdkVersion="30"`)
       - `android.permission.ACCESS_COARSE_LOCATION` (`maxSdkVersion="30"`)
     - Android 12+ BLE permissions:
       - `android.permission.BLUETOOTH_SCAN` (`usesPermissionFlags="0x10000"`, matching `neverForLocation`)
       - `android.permission.BLUETOOTH_CONNECT`
     - Hardware features: `android.hardware.bluetooth_le` (`required="true"`), `android.hardware.location` (`required="false"`).
     - Launcher activity: `com.smartfrisbee.telemetry.MainActivity` (`exported="true"`, `android.intent.action.MAIN` + `android.intent.category.LAUNCHER`).
     - FileProvider: `androidx.core.content.FileProvider` (`authorities="com.smartfrisbee.telemetry.fileprovider"`, `exported="false"`, `grantUriPermissions="true"`, meta-data `android.support.FILE_PROVIDER_PATHS` -> `@ref/0x7f0b0000`).
   - `aapt2 dump resources app-debug.apk` + `aapt2 dump xmltree app-debug.apk --file res/xml/file_paths.xml`:
     - Resource `0x7f0b0000` resolves to `res/xml/file_paths.xml` (`type=XML`) containing `cache-path` (`exports_cache`, `exports/`), `files-path` (`exports_files`, `exports/`), and `external-files-path` (`exports_external_downloads`, `Download/`).

3. **Compiled DEX & Bytecode Verification (`apkanalyzer` / `dexdump`)**:
   - `dexdump` across `classes*.dex` inside `app-debug.apk` confirmed all required M4 Iteration 2 classes and methods are packaged:
     - `Lcom/smartfrisbee/telemetry/ui/charts/TelemetryChartMath;` including `pinchAndPanViewport:(Lcom/smartfrisbee/telemetry/ui/charts/PlotViewport;FFFFFF)Lcom/smartfrisbee/telemetry/ui/charts/PlotViewport;`.
     - `Lcom/smartfrisbee/telemetry/ui/charts/TelemetryChartsKt;`: disassembly (`dexdump -d`) of `TelemetryChartsKt.TelemetryCanvas` confirms 7 calls to `SnapshotStateKt.rememberUpdatedState` (`0493`–`04c4`), single-key `SuspendingPointerInputFilterKt.pointerInput:(Landroidx/compose/ui/Modifier;Ljava/lang/Object;Landroidx/compose/ui/input/pointer/PointerInputEventHandler;)Landroidx/compose/ui/Modifier;` (`0576`), and `TelemetryChartsKt$TelemetryCanvas$gestureModifier$2$1$1` invoking `TelemetryChartMath.pinchAndPanViewport` (`00b078`).
     - `Lcom/smartfrisbee/telemetry/ui/screens/FlightDetailScreenKt;` (`FlightDetailScreen`), plus `HomeScreenKt`, `FlightsScreenKt`, `ExportScreenKt`.
     - `Lcom/smartfrisbee/telemetry/ui/HomeFormatters;` (`formatBlePillText`, `formatCapabilitiesBannerLine`, `formatDeviceBannerLine`, `formatDurationSec`, `formatFlightNumber`, `formatPayloadDecimalKb`, `formatPeakSpeed`, `formatPeakSpin`, `formatSampleCount`, `formatSamplesWithRate`, `formatSavedFlightMetaLine`, `formatSavedTimestamp`, `formatStaticWaitDetail`, `formatTransferProgressLine`, `resolveDiscBadge`).
     - `Lcom/smartfrisbee/telemetry/ui/MainViewModel;` & `Lcom/smartfrisbee/telemetry/ui/AppUiState;` (`flightActionMessage`, `flightActionError`, `clearFlightActionFeedback`, `deleteFlight`, `selectFlight`, `clearSelectedFlight`, `exportCsvToDownloads`, `shareCsv`, etc.).
     - `Lcom/smartfrisbee/telemetry/ui/navigation/AppNavigationKt;` (`SmartFrisbeeApp`, `TopLevelRoutes`).
     - `Lcom/smartfrisbee/telemetry/MainActivity;` (`onCreate`, `onResume`, `syncPermissionState`).

4. **Lint Report (`app/build/reports/lint-results-debug.txt`)**:
   - Line `78`: `0 errors, 8 warnings`.
   - All 8 warnings are non-blocking version/icon advisories (`OldTargetApi`, `AndroidGradlePluginVersion`, 4× `GradleDependency`, `NewerVersionAvailable`, `MissingApplicationIcon`).

5. **Read-Only Reference File Integrity (`sha256sum` & `stat`)**:
   - `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino`: SHA-256 `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`, size `55423`, mtime `2026-11-05 11:40:01.000000000 +0000`.
   - `Code/esp32_pico_imu_telemetry/python_telemetry_logger.py`: SHA-256 `fccdc9552fd2b09b512110cc7bd74e4be364e611951ea4da636644bcb5def57d`, size `4969`, mtime `2026-11-05 11:40:01.000000000 +0000`.
   - `Android App/ANDROID_BLE_APP_SPEC.md`: SHA-256 `0f35a3c31a7bfd06e2b12befa5d68e16983fa467b787e623a511f589af1dd3f6`, size `10533`, mtime `2026-11-23 08:04:41.356283763 +0000`.

---

## 2. Logic Chain

1. Observation 1 confirms `assembleDebug` and `lintDebug` build cleanly under `flock` with exit code `0`.
2. Observation 2 proves the compiled binary manifest in `app-debug.apk` declares all required Android 12+ (`BLUETOOTH_SCAN` with `neverForLocation`, `BLUETOOTH_CONNECT`) and legacy (`maxSdkVersion="30"`) BLE/location permissions, `MainActivity`, and `FileProvider` backed by `res/xml/file_paths.xml`.
3. Observation 3 proves at DEX bytecode level that the M4 Iteration 2 changes—specifically `TelemetryChartMath.pinchAndPanViewport`, single-key `pointerInput(samples)` with `rememberUpdatedState` in `TelemetryChartsKt.TelemetryCanvas`, `FlightDetailScreenKt`, `HomeFormatters`, `MainViewModel` (`clearFlightActionFeedback`/`flightActionMessage`/`flightActionError`), `AppNavigationKt`, and `MainActivity`—are genuinely compiled and packaged into `app-debug.apk`.
4. Observation 4 confirms `lintDebug` passes with `0 errors`.
5. Observation 5 proves the ESP32 `.ino` firmware, `python_telemetry_logger.py`, and `ANDROID_BLE_APP_SPEC.md` match their original SHA-256 checksums and timestamps untouched.

---

## 3. Caveats

- Physical device / Compose UI instrumented multi-touch runtime execution was not performed in this headless environment; gesture wiring was verified via source inspection and `dexdump -d` bytecode verification of `TelemetryChartsKt.TelemetryCanvas`.
- JVM unit test execution (`testDebugUnitTest`) was outside this challenger's scope (covered by `android_challenger_m4_iter2_1`).
- During parallel inspection at `10:00:05Z`, an un-flocked `unzip` of `app-debug.apk` briefly failed while a concurrent Gradle task overwrote the APK; immediately re-running `dexdump` confirmed `app-debug.apk` intact (`Nov 23 10:00`).

---

## 4. Conclusion

**APPROVE** M4 Iteration 2 APK build, manifest, DEX packaging, lint compliance, and reference-file immutability.

---

## 5. Verification Method

1. Rebuild & lint:
   ```bash
   export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
   cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
   flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug lintDebug --no-daemon --console=plain
   ```
2. Inspect APK manifest, `file_paths.xml`, and DEX bytecode:
   ```bash
   "$ANDROID_HOME/cmdline-tools/latest/bin/apkanalyzer" manifest print app/build/outputs/apk/debug/app-debug.apk
   "$ANDROID_HOME/build-tools/36.0.0/aapt2" dump xmltree app/build/outputs/apk/debug/app-debug.apk --file res/xml/file_paths.xml
   ```
   Extract `classes*.dex` and inspect with `"$ANDROID_HOME/build-tools/36.0.0/dexdump" -f` / `-d`.
3. Verify lint (`app/build/reports/lint-results-debug.txt` -> `0 errors`) and checksums:
   ```bash
   sha256sum \
     "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino" \
     "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/python_telemetry_logger.py" \
     "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/ANDROID_BLE_APP_SPEC.md"
   ```
4. **Invalidation conditions**: Non-zero Gradle exit code, any lint error in `lint-results-debug.txt`, missing BLE permissions/`FileProvider`/Iter 2 DEX classes or methods in `app-debug.apk`, or any SHA-256 mismatch on the three read-only reference files.
