# M1 Iteration 1 Review & Challenge Handoff Report

**Handoff Type:** Hard (Review Complete)  
**Verdict:** `APPROVE`  
**Overall Adversarial Risk Assessment:** `LOW`

---

## Review Summary

**Verdict**: **APPROVE**

All Milestone M1 Iteration 1 deliverables in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1` conform to `ANDROID_BLE_APP_SPEC.md` and `orchestrator_1/PROJECT.md`. No integrity violations, dummy facades, or hardcoded test bypasses were found. `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino` is confirmed completely untouched.

---

## 1. Observation

### 1.1 Gradle Configuration & Toolchain Inspection
- `settings.gradle.kts` (lines 1–25): configures `pluginManagement` (`google`, `mavenCentral`, `gradlePluginPortal`), `dependencyResolutionManagement` (`FAIL_ON_PROJECT_REPOS`, `google`, `mavenCentral`), `rootProject.name = "SmartFrisbeeTelemetry"`, `include(":app")`.
- `gradle.properties` (lines 1–11): sets `org.gradle.java.home=/home/ayman/Android/jdks/jdk-21`, `org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8`, `org.gradle.parallel=true`, `org.gradle.caching=true`, `android.useAndroidX=true`, `kotlin.code.style=official`, `android.nonTransitiveRClass=true`.
- `local.properties` (lines 1–2): `sdk.dir=/home/ayman/Android/Sdk`.
- `gradle/wrapper/gradle-wrapper.properties` (lines 1–8): `distributionUrl=https\://services.gradle.org/distributions/gradle-8.14.3-bin.zip`.
- `build.gradle.kts` (lines 1–8): `com.android.application` `8.13.2`, `org.jetbrains.kotlin.android` `2.3.21`, `org.jetbrains.kotlin.plugin.compose` `2.3.21`, `org.jetbrains.kotlin.plugin.serialization` `2.3.21`.
- `app/build.gradle.kts` (lines 1–80):
  - `namespace = "com.smartfrisbee.telemetry"`, `applicationId = "com.smartfrisbee.telemetry"`
  - `compileSdk = 36`, `minSdk = 26`, `targetSdk = 35`
  - `compileOptions` Java 17; `kotlin.compilerOptions.jvmTarget = JvmTarget.JVM_17`
  - `buildFeatures { compose = true }`, `testOptions { unitTests.isReturnDefaultValues = true }`
  - Dependencies: `compose-bom:2026.06.01`, `core-ktx:1.18.0`, `activity-compose:1.13.0`, `lifecycle-runtime-compose:2.10.0`, `lifecycle-viewmodel-compose:2.10.0`, `navigation-compose:2.9.8`, `material3`, `material-icons-extended`, `kotlinx-coroutines-android:1.11.0`, `kotlinx-serialization-json:1.11.0`, `junit:4.13.2`, `kotlinx-coroutines-test:1.11.0`.

### 1.2 Manifest, Permissions, Resources & Activity Stub Inspection
- `app/src/main/AndroidManifest.xml` (lines 1–61) & merged manifest `app/build/intermediates/merged_manifests/debug/processDebugManifest/AndroidManifest.xml` (lines 1–125):
  - Legacy permissions with `android:maxSdkVersion="30"`: `BLUETOOTH`, `BLUETOOTH_ADMIN`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`.
  - Android 12+ permissions: `BLUETOOTH_SCAN` with `android:usesPermissionFlags="neverForLocation"` (and `tools:targetApi="s"`), `BLUETOOTH_CONNECT`.
  - Hardware feature: `<uses-feature android:name="android.hardware.bluetooth_le" android:required="true" />`.
  - `MainActivity` declared with `android:exported="true"`, `MAIN`/`LAUNCHER` intent-filter.
  - `androidx.core.content.FileProvider` declared with `android:authorities="${applicationId}.fileprovider"` (merged as `"com.smartfrisbee.telemetry.fileprovider"`), `android:exported="false"`, `android:grantUriPermissions="true"`, `meta-data` `android.support.FILE_PROVIDER_PATHS` -> `@xml/file_paths`.
- `app/src/main/res/xml/file_paths.xml` (lines 1–18):
  - `<cache-path name="exports_cache" path="exports/" />`
  - `<files-path name="exports_files" path="exports/" />`
  - `<external-files-path name="exports_external_downloads" path="Download/" />`
- `app/src/main/res/values/strings.xml` (lines 1–8): defines `app_name` (`Smart Frisbee Telemetry`), `ble_permission_rationale`, `location_permission_rationale`, `csv_share_chooser_title`.
- `app/src/main/res/values/themes.xml` (lines 1–5): defines `Theme.SmartFrisbeeTelemetry` with parent `android:Theme.Material.Light.NoActionBar`.
- `app/src/main/java/com/smartfrisbee/telemetry/MainActivity.kt` (lines 1–37): Compose `ComponentActivity` stub rendering `R.string.app_name` inside `MaterialTheme` + `Scaffold` with `enableEdgeToEdge()`.

### 1.3 Domain Models, Contracts & Isolation Inspection
- `app/src/main/java/com/smartfrisbee/telemetry/model/BleUuids.kt`:
  - `SERVICE_UUID = 7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f`
  - `STATUS_CHAR_UUID = 7c8a0001-9f2b-4c1a-8e3d-1a2b3c4d5e6f`
  - `DATA_CHAR_UUID = 7c8a0002-9f2b-4c1a-8e3d-1a2b3c4d5e6f`
  - `CONTROL_CHAR_UUID = 7c8a0003-9f2b-4c1a-8e3d-1a2b3c4d5e6f`
  - `CCCD_UUID = 00002902-0000-1000-8000-00805f9b34fb`
  - `TARGET_MTU = 247`, `STATUS_PAYLOAD_BYTES = 12`, `DATA_HEADER_BYTES = 6`, `TELEMETRY_SAMPLE_BYTES = 32`, `MAX_SAMPLES_PER_CHUNK_AT_TARGET_MTU = 7`, opcodes `0x01`–`0x05`.
- `DiscState.kt`, `TelemetryModels.kt`, `ControlCommand.kt`, `Contracts.kt`: match all `PROJECT.md` Interface Contracts (`BleTransport`, `FlightRepository`, `CsvExportPort`, `DiscState`, `StatusFlags`, `DiscStatus`, `SampleFlags`, `TelemetrySample`, `TelemetryChunk`, `FlightSummary`, `SavedFlightMeta`, `SavedFlight`, `PartialTransferState`, `BleConnectionState`, `DiscoveredBleDevice`, `TransferProgress`, `ControlCommand`).
- Pure-Kotlin isolation check (`grep_search` for `import android.` in `app/src/main/java/com/smartfrisbee/telemetry/model/`): `No results found`.

### 1.4 Independent Build, Test & Firmware Integrity Commands
1. **Initial run (transient concurrency collision observed):**
   - Command: `export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk" && cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1" && ./gradlew assembleDebug testDebugUnitTest --no-daemon`
   - Result: Exit code `1` at `:app:mergeExtDexDebug` (`Could not set file mode 644 on '.../mergeExtDexDebug/classes.dex'`).
   - Root cause verified via `ps aux`: PID `433696` (a concurrent `./gradlew assembleDebug testDebugUnitTest --no-daemon --rerun-tasks` process from a parallel track) was mutating `app/build/` simultaneously.
2. **Clean standalone verification run:**
   - Command: `export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk" && cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1" && ./gradlew assembleDebug testDebugUnitTest --no-daemon && ls -lh app/build/outputs/apk/debug/app-debug.apk && cat app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.model.ModelContractsTest.xml`
   - Result: Exit code `0` (`BUILD SUCCESSFUL in 30s`, `43 actionable tasks: 2 from cache, 41 up-to-date`).
   - APK verified: `-rw-r--r-- 1 ayman ayman 19M Nov 23 08:36 app/build/outputs/apk/debug/app-debug.apk`.
   - Test XML: `tests="10" skipped="0" failures="0" errors="0"`.
3. **Fresh uncached unit test execution:**
   - Command: `export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk" && cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1" && ./gradlew testDebugUnitTest --rerun --no-daemon && sha256sum "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"`
   - Result: Exit code `0` (`BUILD SUCCESSFUL in 23s`, `:app:testDebugUnitTest` executed fresh).
4. **ESP32 Firmware Integrity:**
   - `stat` & `sha256sum` on `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino`:
     - `Size: 55423`, `Modify: 2026-11-05 11:40:01.000000000 +0000`
     - `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada` (matches baseline unmodified state).

---

## Findings

### [Minor] Finding 1 — Library Version Strings Differ Slightly from `PROJECT.md` Toolchain Notes
- **What**: `app/build.gradle.kts` uses `compose-bom:2026.06.01`, `navigation-compose:2.9.8`, `lifecycle-viewmodel-compose:2.10.0`, and `kotlinx-serialization-json:1.11.0`, whereas `PROJECT.md` (lines 11, 13) references `compose-bom:2026.11.01`, `navigation-compose:2.10.2`, `lifecycle-viewmodel-compose:2.11.1`, and `kotlinx-serialization-json:1.13.0`.
- **Where**: `app/build.gradle.kts:55-75` vs `orchestrator_1/PROJECT.md:11-13`.
- **Why**: Actual resolved versions in `app/build.gradle.kts` are valid published artifacts and compile/link cleanly, while `PROJECT.md` listed slightly newer speculative version numbers.
- **Suggestion**: Optionally update `PROJECT.md` lines 11–13 to record the actual pinned versions (`2026.06.01`, `2.9.8`, `2.10.0`, `1.11.0`). Non-blocking.

### [Minor] Finding 2 — Concurrent Gradle Invocations Race on Shared `app/build/`
- **What**: Running two `./gradlew` builds simultaneously against `Android App/test_app_ver1` caused `:app:mergeExtDexDebug` to fail on `chmod 644` of `classes.dex` in our first run (`task-35`).
- **Where**: `Android App/test_app_ver1/app/build/intermediates/dex/debug/mergeExtDexDebug/classes.dex`.
- **Why**: Gradle does not lock `app/build/intermediates/` across independent `--no-daemon` invocations by separate agents.
- **Suggestion**: Ensure the orchestrator serializes Gradle build/test invocations across parallel tracks (`M2`, `M3`, `E2E`). Not an M1 code defect.

---

## Verified Claims

- `settings.gradle.kts`, `gradle.properties`, `local.properties`, `build.gradle.kts`, `app/build.gradle.kts` match M1 spec → verified via `view_file` + `assembleDebug` → **pass**
- BLE permissions (`BLUETOOTH_SCAN` with `neverForLocation`, `BLUETOOTH_CONNECT`, legacy `BLUETOOTH`/`BLUETOOTH_ADMIN`/`ACCESS_FINE_LOCATION`/`ACCESS_COARSE_LOCATION` with `maxSdkVersion="30"`, `hardware.bluetooth_le`) → verified via `view_file` on source & merged `AndroidManifest.xml` → **pass**
- `FileProvider` authority (`${applicationId}.fileprovider` -> `com.smartfrisbee.telemetry.fileprovider`), `exported="false"`, `grantUriPermissions="true"`, and `@xml/file_paths` (`cache-path exports/`, `files-path exports/`, `external-files-path Download/`) → verified via `view_file` → **pass**
- Code layout & `model/*.kt` pure-Kotlin isolation (zero `android.*` imports) → verified via `find_by_name` + `grep_search` → **pass**
- `./gradlew assembleDebug testDebugUnitTest --no-daemon` exits `0`, produces `app-debug.apk` (`19M`), and passes 10/10 `ModelContractsTest` unit tests → verified via `run_command` (`task-56` & `task-61`) → **pass**
- `esp32_pico_imu_telemetry.ino` unmodified → verified via `stat` & `sha256sum` → **pass**

---

## Challenge Report (Adversarial Notes for Downstream M2/M3)

**Overall risk assessment**: `LOW` (for M1 deliverables).

### [Low] Challenge 1 — `StatusFlags` / `SampleFlags` Primary Constructor Consistency
- **Assumption challenged**: Callers construct `StatusFlags` / `SampleFlags` with consistent boolean flags and `raw` bitmask.
- **Attack scenario**: Direct call `StatusFlags(psramFull = true, raw = 0)` bypasses `fromRaw()` and leaves `psramFull != ((raw and 0x01) != 0)`.
- **Blast radius**: Low; only affects caller misuse if someone avoids `fromRaw()`.
- **Mitigation**: Downstream `BinaryCodec` in M2 must exclusively use `StatusFlags.fromRaw(...)` and `SampleFlags.fromRaw(...)`.

### [Low] Challenge 2 — `PartialTransferState` `sampleCount` Allocation Size (`Int` vs `uint32`)
- **Assumption challenged**: `DiscStatus.sampleCount` (`Long`, `uint32`) fits safely in `PartialTransferState.sampleCount` (`Int`).
- **Attack scenario**: A corrupted or adversarial `STATUS` packet reports `sample_count = 0xFFFFFFFFL` (`4,294,967,295`). Passing `sampleCount.toInt()` directly to `Array<TelemetrySample?>(sampleCount)` would throw `NegativeArraySizeException` or `OutOfMemoryError`.
- **Blast radius**: App crash on malformed BLE packet in M3.
- **Mitigation**: M3 `TelemetryTransferManager` must validate `status.sampleCount` against a sane upper bound (e.g., max PSRAM capacity ~`65_536` or `1_000_000` samples) before allocating `PartialTransferState` buffers.

### [Low] Challenge 3 — `FileProvider` Path Alignment in M2 `AndroidCsvExporter`
- **Assumption challenged**: `AndroidCsvExporter` writes shareable CSV files into paths covered by `res/xml/file_paths.xml`.
- **Attack scenario**: Writing directly to `context.cacheDir` root (`cacheDir/flight.csv` instead of `cacheDir/exports/flight.csv`) or `filesDir` root causes `FileProvider.getUriForFile(...)` to throw `IllegalArgumentException: Failed to find configured root`.
- **Blast radius**: Share Sheet CSV export fails at runtime in M2/M4.
- **Mitigation**: Ensure M2 writes shareable CSVs under `File(context.cacheDir, "exports")`, `File(context.filesDir, "exports")`, or `context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)`.

## Coverage Gaps / Unverified Items
- On-device runtime BLE permission dialog flow, `BluetoothGatt` callbacks, and `FileProvider.getUriForFile` runtime execution — deferred to M2/M3/M4 (expected for M1 skeleton).

---

## 2. Logic Chain

1. Direct inspection of all Gradle files (`settings.gradle.kts`, `gradle.properties`, `local.properties`, `build.gradle.kts`, `app/build.gradle.kts`) and execution of `./gradlew assembleDebug testDebugUnitTest --no-daemon` confirm the toolchain and project skeleton compile and link cleanly on Temurin JDK 21 and Android SDK 36 (Observations 1.1, 1.4).
2. Inspection of both `app/src/main/AndroidManifest.xml` and the merged debug manifest confirms all Android 12+ (`BLUETOOTH_SCAN` with `neverForLocation`, `BLUETOOTH_CONNECT`), Android <=11 (`maxSdkVersion="30"` on `BLUETOOTH`, `BLUETOOTH_ADMIN`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`), `bluetooth_le` feature, and `FileProvider` authority/permissions match `ANDROID_BLE_APP_SPEC.md` and `PROJECT.md` (Observation 1.2).
3. Inspection of `model/*.kt` and `ModelContractsTest.kt` alongside `grep_search` (`import android.` absent) and fresh execution of `./gradlew testDebugUnitTest --rerun --no-daemon` confirm all M1 domain contracts are pure-JVM testable and faithful to the GATT UUIDs, opcodes, bitmasks, and unit rules (Observations 1.3, 1.4).
4. `stat` and `sha256sum` confirm `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino` has not been modified (Observation 1.4).

---

## 3. Caveats

- Only JVM unit tests (`ModelContractsTest`, 10 tests) and debug APK assembly (`assembleDebug`) were executed; instrumented Android device tests (`connectedDebugAndroidTest`) were not run because M1 has no runtime BLE/UI logic beyond the `MainActivity` stub and no connected device was targeted.
- Our first `./gradlew` invocation (`task-35`) encountered a transient race with a concurrent `--rerun-tasks` Gradle process; subsequent serialized runs (`task-49`, `task-56`, `task-61`) all succeeded cleanly with exit code `0`.

---

## 4. Conclusion

**APPROVE.** Milestone M1 Iteration 1 passes independent verification of build configuration, debug APK generation, unit tests (`10/10`), BLE permissions, `FileProvider` configuration, package layout, pure-Kotlin domain contracts, and ESP32 firmware immutability. Downstream M2/M3 workers should note the three low-risk adversarial hardening points above (`fromRaw`, `sampleCount` bounds check before allocation, and `exports/` subdirectory alignment for `FileProvider`).

---

## 5. Verification Method

Run independently (when no other Gradle build is active on `test_app_ver1`):
```bash
export JAVA_HOME="$HOME/Android/jdks/jdk-21"
export ANDROID_HOME="$HOME/Android/Sdk"
cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
./gradlew assembleDebug testDebugUnitTest --no-daemon
./gradlew testDebugUnitTest --rerun --no-daemon
ls -lh app/build/outputs/apk/debug/app-debug.apk
cat app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.model.ModelContractsTest.xml
sha256sum "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"
```
**Expected:** Exit code `0` on both Gradle commands, `app-debug.apk` present (`19M`), `TEST-com.smartfrisbee.telemetry.model.ModelContractsTest.xml` reports `tests="10" skipped="0" failures="0" errors="0"`, and `sha256sum` equals `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`.  
**Invalidation conditions:** Any edits to Gradle configuration, `AndroidManifest.xml`, `res/`, or `model/*.kt` invalidate this review.
