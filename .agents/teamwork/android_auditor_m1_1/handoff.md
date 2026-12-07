# M1 Iteration 1 Forensic Integrity Audit Handoff Report

**Handoff Type:** Hard (Audit Complete)

---

## Forensic Audit Report

**Work Product**: `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1` (Milestone M1 Iteration 1)  
**Profile**: General Project (Integrity Mode: `development`, read directly from `ORIGINAL_REQUEST.md`)  
**Verdict**: **CLEAN**

### Phase Results
- **Toolchain & Project File Existence**: PASS — Verified Temurin JDK 21 (`21.0.13.1+2-LTS`) at `/home/ayman/Android/jdks/jdk-21`, Android SDK (`platforms/android-36`, `build-tools/36.0.0`) at `/home/ayman/Android/Sdk`, Gradle `8.14.3` wrapper, Gradle configs (`settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `local.properties`, `app/build.gradle.kts`), manifest, resources, `MainActivity.kt`, `model/*.kt`, and `ModelContractsTest.kt`.
- **Source & Manifest Completeness (No Dummy/Facade Stubs Beyond M1 Scope)**: PASS — `model/BleUuids.kt`, `DiscState.kt`, `TelemetryModels.kt`, `ControlCommand.kt`, and `Contracts.kt` implement genuine domain models, unsigned bounds checks (`uint8`/`uint16`/`uint32`), bitmask decoding, spin unit formulas (`magSpinRpm = magSpinDps / 6.0`, `magSpinHz = magSpinDps / 360.0`), zero-rate guards, and pure-Kotlin interfaces (`0` `import android` matches). `AndroidManifest.xml` declares all required Android 12+ and legacy `maxSdkVersion="30"` BLE/location permissions, `bluetooth_le` feature, and `FileProvider`. `MainActivity.kt` is an intentional minimal M1 Compose entry-point stub per `PROJECT.md`.
- **Pre-Populated / Fabricated Artifact Detection**: PASS — All files matching `*result*`/`*output*` under `test_app_ver1/app/build/` are genuine Gradle build/test artifacts, and re-running with `--rerun-tasks` regenerated `app-debug.apk` and `TEST-com.smartfrisbee.telemetry.model.ModelContractsTest.xml` with fresh timestamps.
- **Independent Build & Unit Test Execution**: PASS — `./gradlew assembleDebug testDebugUnitTest --no-daemon --rerun-tasks` exited `0` (`43 actionable tasks: 43 executed` in `1m 7s`), producing a `19M` `app-debug.apk` and passing `10/10` unit tests (`skipped="0" failures="0" errors="0"`).
- **Unit Test Genuineness (`ModelContractsTest.kt`)**: PASS — All 10 `@Test` methods execute real assertions against `BleUuids`, `DiscState`, `StatusFlags`, `SampleFlags`, `DiscStatus`, `TelemetrySample`, `TelemetryChunk`, `PartialTransferState`, `TransferProgress`, `BleConnectionState`, `ControlCommand`, and pure-JVM contract fakes. Zero `@Ignore`, `Assume.*`, or trivial `assertTrue(true)` assertions found.
- **ESP32 Firmware Immutability**: PASS — `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino` retains size `55423`, mtime `2026-11-05 11:40:01.000000000 +0000`, and SHA-256 `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`.

---

## 1. Observation

1. **Ground-Truth Constraints (`ORIGINAL_REQUEST.md` & `PROJECT.md`)**:
   - `ORIGINAL_REQUEST.md` line 8 specifies `Integrity mode: development`.
   - `ORIGINAL_REQUEST.md` lines 5, 12, 24, 34 require delivering the project inside `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1` and leaving `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino` unmodified.
   - `PROJECT.md` line 67 & line 169 define M1 scope as Gradle/SDK bootstrap, `AndroidManifest.xml`, `res/**`, `model/**`, and initial `MainActivity.kt` stub (`M1 stub -> M4 full Compose entry point`).

2. **Toolchain & Source Inspection**:
   - `/home/ayman/Android/jdks/jdk-21/bin/java -version`: `openjdk version "21.0.13.1" 2026-11-17 LTS`, `OpenJDK Runtime Environment Temurin-21.0.13.1+2 (build 21.0.13.1+2-LTS)`.
   - `/home/ayman/Android/Sdk/platforms/android-36` and `/home/ayman/Android/Sdk/build-tools/36.0.0` exist on disk.
   - All 21 non-build files listed in `android_worker_m1_1/handoff.md` exist in `Android App/test_app_ver1`.
   - `AndroidManifest.xml` (lines 6–31, 49–57): declares `BLUETOOTH`, `BLUETOOTH_ADMIN`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` with `android:maxSdkVersion="30"`; `BLUETOOTH_SCAN` with `android:usesPermissionFlags="neverForLocation"`; `BLUETOOTH_CONNECT`; `<uses-feature android:name="android.hardware.bluetooth_le" android:required="true" />`; and `androidx.core.content.FileProvider` (`${applicationId}.fileprovider` -> `@xml/file_paths`).
   - `model/BleUuids.kt` (lines 6–24): UUIDs `7c8a0000`–`7c8a0003-9f2b-4c1a-8e3d-1a2b3c4d5e6f`, `CCCD_UUID` `00002902-0000-1000-8000-00805f9b34fb`, `TARGET_MTU = 247`, `STATUS_PAYLOAD_BYTES = 12`, `DATA_HEADER_BYTES = 6`, `TELEMETRY_SAMPLE_BYTES = 32`, opcodes `0x01`–`0x05`.
   - `model/DiscState.kt`, `TelemetryModels.kt`, `ControlCommand.kt`, `Contracts.kt`: implement complete M1 domain models, `init { require(...) }` unsigned range guards, and pure-Kotlin interfaces (`BleTransport`, `FlightRepository`, `CsvExportPort`). `grep -Rn "import android" ".../model/"` returned `NONE`.

3. **Independent Fresh Build & Test Output**:
   Command executed:
   ```bash
   export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk" && cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1" && ./gradlew --version --no-daemon && ./gradlew assembleDebug testDebugUnitTest --no-daemon --rerun-tasks && ls -lh app/build/outputs/apk/debug/app-debug.apk && cat app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.model.ModelContractsTest.xml
   ```
   Observed output (excerpts):
   ```text
   Gradle 8.14.3
   Launcher JVM:  21.0.13.1 (Eclipse Adoptium 21.0.13.1+2-LTS)
   Daemon JVM:    /home/ayman/Android/jdks/jdk-21 (from org.gradle.java.home)
   ...
   > Task :app:compileDebugKotlin
   > Task :app:packageDebug
   > Task :app:assembleDebug
   > Task :app:compileDebugUnitTestKotlin
   > Task :app:testDebugUnitTest

   BUILD SUCCESSFUL in 1m 7s
   43 actionable tasks: 43 executed
   -rw-r--r-- 1 ayman ayman 19M Nov 23 08:36 app/build/outputs/apk/debug/app-debug.apk
   <?xml version="1.0" encoding="UTF-8"?>
   <testsuite name="com.smartfrisbee.telemetry.model.ModelContractsTest" tests="10" skipped="0" failures="0" errors="0" timestamp="2026-11-23T08:36:59.832Z" hostname="ayman-arch-thinkpad" time="0.284">
     <properties/>
     <testcase name="bleUuidsAndOpcodesMatchSpec" classname="com.smartfrisbee.telemetry.model.ModelContractsTest" time="0.011"/>
     <testcase name="contractsCanBeFakedOnPureJvm" classname="com.smartfrisbee.telemetry.model.ModelContractsTest" time="0.231"/>
     <testcase name="discStatusUnsignedBoundsAndZeroRateGuard" classname="com.smartfrisbee.telemetry.model.ModelContractsTest" time="0.008"/>
     <testcase name="controlCommandOpcodesAndUnsignedPayloads" classname="com.smartfrisbee.telemetry.model.ModelContractsTest" time="0.005"/>
     <testcase name="sampleFlagsBitmaskAndUnsignedWordHandling" classname="com.smartfrisbee.telemetry.model.ModelContractsTest" time="0.003"/>
     <testcase name="transferProgressAndConnectionState" classname="com.smartfrisbee.telemetry.model.ModelContractsTest" time="0.001"/>
     <testcase name="telemetryChunkAndPartialTransferHelpers" classname="com.smartfrisbee.telemetry.model.ModelContractsTest" time="0.009"/>
     <testcase name="discStateMappingAndStaticControlGating" classname="com.smartfrisbee.telemetry.model.ModelContractsTest" time="0.0"/>
     <testcase name="statusFlagsBitmaskAndUnsignedByteHandling" classname="com.smartfrisbee.telemetry.model.ModelContractsTest" time="0.001"/>
     <testcase name="telemetrySampleDerivedSpinAndUnsignedBounds" classname="com.smartfrisbee.telemetry.model.ModelContractsTest" time="0.008"/>
     <system-out><![CDATA[]]></system-out>
     <system-err><![CDATA[]]></system-err>
   </testsuite>
   ```

4. **Test Assertion Scan & Firmware Integrity Output**:
   ```text
   === GREP ANDROID IN MODEL ===
   NONE
   === GREP IGNORE/ASSUME IN TESTS ===
   NONE
   === ESP32 INO FINAL CHECK ===
   Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino | size=55423 | mtime=2026-11-05 11:40:01.000000000 +0000
   c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada  Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino
   ```

---

## 2. Logic Chain

1. All M1 artifacts declared in `PROJECT.md` and `android_worker_m1_1/handoff.md` were directly observed on disk, and the JDK 21 / Android SDK 36 toolchain binaries were verified directly (Observation 2).
2. Line-by-line inspection of `AndroidManifest.xml`, `res/*`, and `model/*.kt` confirms authentic implementation of all M1 BLE permissions, `FileProvider` configuration, GATT UUIDs, bitmasks, unsigned field bounds, and pure-Kotlin interfaces matching `ANDROID_BLE_APP_SPEC.md`, with only `MainActivity.kt` intentionally scoped as a minimal Compose stub per `PROJECT.md` (Observation 1, 2).
3. Executing `./gradlew assembleDebug testDebugUnitTest --no-daemon --rerun-tasks` forced re-execution of all 43 Gradle tasks (bypassing cached/pre-existing outputs), compiled Kotlin source and tests from scratch, packaged a fresh `19M` `app-debug.apk`, and produced a fresh `ModelContractsTest.xml` with `10` executed, `0` skipped, `0` failed, `0` errored tests (Observation 3).
4. Inspection of `ModelContractsTest.kt` (lines 17–334) and pattern scan confirms all 10 tests assert real invariants and edge bounds without `@Ignore`, `Assume`, or trivial `assertTrue(true)` stubs (Observation 2, 4).
5. `stat` and `sha256sum` on `esp32_pico_imu_telemetry.ino` confirm its mtime (`2026-11-05 11:40:01`) and SHA-256 (`c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`) are unchanged (Observation 4).
6. Applying `development` mode rules from `ORIGINAL_REQUEST.md`, no prohibited integrity violations exist.

---

## 3. Caveats

- **Dependency minor-version delta vs `PROJECT.md` overview**: `PROJECT.md` line 11/13 lists `compose-bom:2026.11.01`, `navigation-compose:2.10.2`, `lifecycle-viewmodel-compose:2.11.1`, `kotlinx-serialization-json:1.13.0`, whereas `app/build.gradle.kts` pins `compose-bom:2026.06.01`, `navigation-compose:2.9.8`, `lifecycle-viewmodel-compose:2.10.0`, `kotlinx-serialization-json:1.11.0` (consistent with `android_worker_m1_1/handoff.md`). All pinned versions resolve and build cleanly; this is not an integrity violation.
- **No on-device APK installation/runtime BLE test**: Out of scope for M1 (no physical ESP32/Android emulator attached; M3/M4 cover BLE/UI logic).
- **Non-git workspace**: Firmware immutability was verified via `stat` and `sha256sum` rather than `git diff`.

---

## 4. Conclusion

**VERDICT: CLEAN.** Milestone M1 Iteration 1 deliverables in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1` pass all forensic integrity checks under `development` mode. The user-space JDK 21 and Android SDK 36 toolchain is genuine, the M1 source/manifest/model files conform to `ANDROID_BLE_APP_SPEC.md` and `PROJECT.md`, a forced-rerun `./gradlew assembleDebug testDebugUnitTest --no-daemon --rerun-tasks` succeeds with `10/10` genuine unit tests passing, and `esp32_pico_imu_telemetry.ino` is untouched.

---

## 5. Verification Method

Re-run the forced build/test and integrity commands independently:
```bash
export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
./gradlew assembleDebug testDebugUnitTest --no-daemon --rerun-tasks
cat app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.model.ModelContractsTest.xml
sha256sum "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"
```
**Invalidation conditions**: Any modification to files under `Android App/test_app_ver1/` or `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino` invalidates this audit and requires re-verification.
